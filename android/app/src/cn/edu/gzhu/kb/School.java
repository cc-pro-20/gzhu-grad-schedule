package cn.edu.gzhu.kb;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 广州大学研究生系统客户端：CAS 登录 + 课表数据。
 * 逻辑与 server/server.js 保持一致（同一套接口、同一套字段映射）。
 */
public final class School {

    public static final String CAS_HOST = "https://newcas.gzhu.edu.cn";
    public static final String APP_HOST = "https://yjsyxt.gzhu.edu.cn";
    public static final String APP = "/gsapp/sys/yddwdkbapp";
    /** 注意：`*` 必须原样保留，编码成 %2A 会被服务端拒绝(403) */
    public static final String RAW_TARGET = APP + "/*default/index.do";

    private final Http.Jar jar = new Http.Jar();
    private String userId = "";
    private String userName = "";
    private volatile boolean warmed = false;

    public School() {}

    /** 用落盘恢复的 cookie 构造，复用已有会话（后台刷新时省一次登录） */
    public School(String userId, String userName, java.util.Map<String, String> cookies) {
        if (cookies != null) jar.restore(cookies);
        this.userId = userId == null ? "" : userId;
        this.userName = userName == null ? "" : userName;
    }

    public String userId() { return userId; }
    public String userName() { return userName; }
    public Http.Jar jar() { return jar; }

    /** 已有会话时跳过登录；否则返回 false 需要调用方先 login() */
    public boolean hasSession() {
        return jar.has("GS_SESSIONID");
    }

    public static final class Fail extends Exception {
        public final boolean authFailed;
        public Fail(String msg, boolean authFailed) {
            super(msg);
            this.authFailed = authFailed;
        }
    }

    /** 学校安全设备限流/拦截时的统一提示（403 或 GIF 拦截页） */
    public static final String MSG_BLOCKED =
        "学校系统限制了访问（请求过于频繁），请稍后重试";

    /** 判断响应是不是被前置安全设备拦截了（403 或一张 GIF） */
    public static boolean isBlocked(Http.Resp r) {
        if (r == null) return false;
        if (r.status == 403 || r.status == 429) return true;
        return r.body != null && r.body.startsWith("GIF8");
    }

    /** 把底层网络异常翻译成用户看得懂的话 */
    private static String netMsg(Exception e) {
        String m = e == null || e.getMessage() == null ? "" : e.getMessage();
        if (e instanceof java.net.SocketTimeoutException
            || m.toLowerCase().contains("timed out")) {
            return "连接学校系统超时，请检查网络或稍后重试";
        }
        if (m.contains("Unexpected end of file") || m.contains("Connection reset")
            || m.contains("EOF")) {
            return "学校系统中断了连接（可能限制访问），请稍后重试";
        }
        return "连接学校系统失败：" + (m.isEmpty() ? "网络异常" : m);
    }

    /** CAS 账密登录，成功后 jar 内已有 GS_SESSIONID */
    public void login(String un, String pd) throws Exception {
        String svc = Http.enc(APP_HOST + RAW_TARGET);
        String loginUrl = CAS_HOST + "/cas/login?service=" + svc;

        // 获取登录票据。只重试一次：重试过多会被前置安全设备当成爬虫限流，
        // 反而让"下一次打开就能好"变成"越试越被拦"。
        String lt = null;
        String execution = null;
        Exception lastErr = null;
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                Http.Resp page = Http.get(loginUrl, jar, browserNav(null, false));
                if (isBlocked(page)) throw new Fail(MSG_BLOCKED, false);
                lt = first(page.body, "name=\"lt\"\\s+value=\"([^\"]+)\"");
                execution = first(page.body, "name=\"execution\"\\s+value=\"([^\"]+)\"");
                if (lt != null) break;
                lastErr = new Fail("认证服务未返回登录票据", false);
            } catch (Fail e) {
                throw e;
            } catch (Exception e) {
                lastErr = e;
            }
            if (attempt < 2) Thread.sleep(1500L);
        }
        if (lt == null) {
            if (lastErr instanceof Fail) throw lastErr;
            throw new Fail(netMsg(lastErr instanceof Exception ? (Exception) lastErr : null), false);
        }
        if (execution == null) execution = "e1s1";

        Map<String, String> form = new LinkedHashMap<>();
        form.put("un", un);
        form.put("pd", pd);
        form.put("lt", lt);
        form.put("execution", execution);
        form.put("_eventId", "submit");
        form.put("ul", String.valueOf(un.length()));
        form.put("pl", String.valueOf(pd.length()));
        form.put("rsa", Des.strEnc(un + pd + lt, "1", "2", "3"));

        // 提交登录。同样只重试一次网络异常（超时/连接被断开）。
        Http.Resp posted = null;
        lastErr = null;
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                posted = Http.post(loginUrl, Http.form(form), jar, browserNav(loginUrl, true));
                break;
            } catch (Exception e) {
                lastErr = e;
                if (attempt < 2) Thread.sleep(1500L);
            }
        }
        if (posted == null) {
            throw new Fail(netMsg(lastErr instanceof Exception ? (Exception) lastErr : null), false);
        }
        if (isBlocked(posted)) throw new Fail(MSG_BLOCKED, false);
        String loc = posted.header("location");
        if (loc == null) {
            String err = first(posted.body, "id=\"errmsg\"[^>]*>\\s*([^<]+?)\\s*<");
            if (err != null) {
                // 需要验证码之类的提示不算"密码错"，别让上层误以为凭据失效
                boolean credWrong = !err.contains("验证码") && !err.contains("频繁");
                throw new Fail(err.trim(), credWrong);
            }
            throw new Fail("登录未完成：学校系统返回异常(HTTP " + posted.status + ")，请稍后重试", false);
        }

        // 跟随 ticket 换取业务会话。
        // 关键：最后一跳（应用首页）必须在应用域上真正取到一次。
        // 前置的安全设备会在这一步下发长效的 _WEU 令牌，缺少它后续业务接口会被
        // 判为异常客户端并返回 403（一张 GIF）。已用对照实验验证。
        String url = loc;
        int hop = 0;
        Http.Resp last = null;
        while (hop++ < 6) {
            Http.Resp r;
            try {
                r = Http.getRetry(url, jar, html());
            } catch (Exception e) {
                throw new Fail(netMsg(e), false);
            }
            last = r;
            if (r.status >= 300 && r.status < 400) {
                String next = Http.absolute(APP_HOST, r.header("location"));
                if (next == null) break;
                url = next;
                continue;
            }
            break;
        }
        warmed = false; // 交给 ensureWarm() 在首次业务调用前再取一次首页
        if (!jar.has("GS_SESSIONID")) {
            if (isBlocked(last)) throw new Fail(MSG_BLOCKED, false);
            int st = last == null ? 0 : last.status;
            if (st >= 500) {
                // 2026-12 实测：登录（CAS）成功拿到 ticket，但学校课表后端 502 Bad Gateway，
                // 用户看到的是"登录超时/失败"，其实是学校那边挂了
                throw new Fail("学校课表系统暂时不可用（HTTP " + st + "），请稍后再试", false);
            }
            throw new Fail("登录未建立业务会话，请稍后重试", false);
        }

        String body = last == null ? "" : last.body;
        userName = orEmpty(first(body, "USERNAME='([^']*)'"));
        userId = orEmpty(first(body, "USERID='([^']*)'"));
        if (userId.isEmpty()) userId = un;
        if (userName.isEmpty()) userName = un;
    }

    private static Map<String, String> html() {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
        return h;
    }

    /**
     * 模拟浏览器发起的页面/表单请求头。
     *
     * 学校的前置安全设备会检查请求像不像浏览器：只带 Accept 的裸请求
     * 开始被它拦截（403 GIF 或直接断开连接）。补上浏览器必发的
     * Sec-Fetch-* 头，以及表单提交时的 Referer/Origin。
     */
    private static Map<String, String> browserNav(String referer, boolean isPost) {
        Map<String, String> h = html();
        h.put("Sec-Fetch-Dest", "document");
        h.put("Sec-Fetch-Mode", "navigate");
        h.put("Sec-Fetch-Site", isPost ? "same-origin" : "none");
        h.put("Sec-Fetch-User", "?1");
        h.put("Upgrade-Insecure-Requests", "1");
        if (referer != null) {
            h.put("Referer", referer);
            if (isPost) h.put("Origin", CAS_HOST);
        }
        return h;
    }

    private static Map<String, String> apiHeaders() {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Accept", "application/json, text/javascript, */*; q=0.01");
        h.put("X-Requested-With", "XMLHttpRequest");
        h.put("Referer", APP_HOST + RAW_TARGET);
        h.put("Origin", APP_HOST);
        return h;
    }

    /**
     * 首次调用业务接口前先访问一次应用首页，刷新安全设备下发的 _WEU 令牌。
     * 不做这一步时业务接口会稳定返回 403。
     * 若这次访问本身被安全设备拒绝（403 GIF），说明时限已过，需要重试一轮。
     */
    private synchronized void ensureWarm() {
        if (warmed) return;
        for (int i = 0; i < 2 && !warmed; i++) {
            try {
                Http.Resp r = Http.getRetry(APP_HOST + RAW_TARGET, jar, html());
                if (r.status < 400) warmed = true;
            } catch (Exception ignored) {
                // 预热失败不阻断，让后续业务请求自己报错
            }
            if (!warmed) {
                try {
                    Thread.sleep(1000L);
                } catch (InterruptedException ignored) {
                }
            }
        }
    }

    /** 业务接口统一入口：返回 datas 部分 */
    private Object api(String name, Map<String, String> params) throws Exception {
        ensureWarm();
        String url = APP_HOST + APP + "/modules/wdkb/" + name + ".do";
        Http.Resp r = Http.postRetry(url, Http.form(params), jar, apiHeaders());
        if (isBlocked(r)) throw new Fail(MSG_BLOCKED, false);
        if (r.status >= 500) {
            throw new Fail("学校课表系统暂时不可用（HTTP " + r.status + "），请稍后再试", false);
        }
        if (r.status == 401) throw new Fail("登录状态已失效，请重新登录", true);
        Map<String, Object> j = Json.parseObject(r.body);
        if (j == null) throw new Fail("接口 " + name + " 返回异常(" + r.status + ")", false);
        String code = Json.str(j, "code");
        if (code != null && !"0".equals(code)) {
            throw new Fail(Json.str(j, "msg", "接口 " + name + " 返回 code=" + code), false);
        }
        return j.get("datas");
    }

    @SuppressWarnings("unchecked")
    private static List<Object> rowsOf(Object datas, String key) {
        Map<String, Object> d = Json.obj(datas);
        if (d == null) return new ArrayList<>();
        Map<String, Object> inner = Json.obj(d.get(key));
        if (inner == null) return new ArrayList<>();
        List<Object> rows = Json.arr(inner, "rows");
        return rows == null ? new ArrayList<Object>() : rows;
    }

    /** 可选学年学期 */
    public List<Map<String, Object>> terms() throws Exception {
        List<Object> rows = rowsOf(api("kfdxnxqcx", new LinkedHashMap<String, String>()), "kfdxnxqcx");
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object o : rows) {
            Map<String, Object> r = Json.obj(o);
            if (r == null) continue;
            Map<String, Object> t = new LinkedHashMap<>();
            t.put("dm", Json.str(r, "XNXQDM", ""));
            t.put("mc", Json.str(r, "XNXQDM_DISPLAY", ""));
            out.add(t);
        }
        return out;
    }

    /** 当前周次与本周日期 */
    public Map<String, Object> weeks() throws Exception {
        ensureWarm();
        String url = APP_HOST + APP + "/modules/wdkb/getXnxqdyzc.do";
        Http.Resp r = Http.postRetry(url, "", jar, apiHeaders());
        if (isBlocked(r)) throw new Fail(MSG_BLOCKED, false);
        if (r.status >= 500) {
            throw new Fail("学校课表系统暂时不可用（HTTP " + r.status + "），请稍后再试", false);
        }
        if (r.status == 401) throw new Fail("登录状态已失效，请重新登录", true);
        Map<String, Object> out = new LinkedHashMap<>();
        List<Object> days = new ArrayList<>();
        Integer zc = null;
        String xnxqdm = null;
        Map<String, Object> j = Json.parseObject(r.body);
        if (j != null) {
            List<Object> rows = Json.arr(j, "rqData");
            if (rows != null) {
                for (Object o : rows) {
                    Map<String, Object> d = Json.obj(o);
                    if (d == null) continue;
                    if (zc == null) {
                        String z = Json.str(d, "ZC");
                        zc = z == null ? null : (int) Double.parseDouble(z);
                        xnxqdm = Json.str(d, "XNXQDM");
                    }
                    Map<String, Object> day = new LinkedHashMap<>();
                    day.put("xq", Json.i(d, "XQ", 0));
                    day.put("rq", Json.str(d, "RQ", ""));
                    day.put("jt", "1".equals(Json.str(d, "SFJT")));
                    days.add(day);
                }
            }
        }
        out.put("zc", zc);
        out.put("xnxqdm", xnxqdm);
        out.put("days", days);
        return out;
    }

    /** 节次方案 */
    public List<Map<String, Object>> jieci(String xnxqdm, String xh) throws Exception {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("XNXQDM", xnxqdm);
        p.put("XH", xh);
        List<Object> rows = rowsOf(api("xsskjccx", p), "xsskjccx");
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object o : rows) {
            Map<String, Object> r = Json.obj(o);
            if (r == null) continue;
            Map<String, Object> j = new LinkedHashMap<>();
            j.put("dm", Json.str(r, "DM", ""));
            j.put("jcfadm", Json.str(r, "JCFADM", ""));
            j.put("mc", Json.str(r, "MC", ""));
            j.put("jcfamc", Json.str(r, "JCFAMC", ""));
            j.put("kssj", fmtTime(Json.str(r, "KSSJ")));
            j.put("jssj", fmtTime(Json.str(r, "JSSJ")));
            out.add(j);
        }
        out.sort((a, b) -> num(a.get("dm")) - num(b.get("dm")));
        return out;
    }

    /** 课表原始记录 */
    public List<Map<String, Object>> courses(String xnxqdm) throws Exception {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("XNXQDM", xnxqdm);
        p.put("*order", "+KCDM,-ZCBH,+XQ,+KSJCDM");
        List<Object> rows = rowsOf(api("xspkjgcx", p), "xspkjgcx");
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object o : rows) {
            Map<String, Object> r = Json.obj(o);
            if (r == null) continue;
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("kcmc", Json.str(r, "KCMC", "未命名课程"));
            c.put("kcdm", Json.str(r, "KCDM", ""));
            c.put("jasmc", Json.str(r, "JASMC", ""));
            c.put("jsxm", Json.str(r, "JSXM", ""));
            c.put("xq", Json.i(r, "XQ", 0));
            c.put("ksjcdm", Json.str(r, "KSJCDM", ""));
            c.put("jsjcdm", Json.str(r, "JSJCDM", ""));
            c.put("jcfadm", Json.str(r, "JCFADM", ""));
            c.put("zcbh", Json.str(r, "ZCBH", ""));
            c.put("zcmc", Json.str(r, "ZCMC", ""));
            c.put("kssj", fmtTime(Json.str(r, "KSSJ")));
            c.put("jssj", fmtTime(Json.str(r, "JSSJ")));
            c.put("bjmc", Json.str(r, "BJMC", ""));
            c.put("kclb", Json.str(r, "KCLBDM_DISPLAY", ""));
            out.add(c);
        }
        return out;
    }

    // ---------------- 工具 ----------------

    /** 把 830 这类整数时间格式化为 08:30 */
    static String fmtTime(String v) {
        if (v == null || v.isEmpty() || "null".equals(v)) return "";
        String s = v.trim();
        if (s.contains(":")) return s;
        while (s.length() < 4) s = "0" + s;
        return s.substring(0, 2) + ":" + s.substring(2, 4);
    }

    static int num(Object o) {
        try {
            return (int) Double.parseDouble(String.valueOf(o));
        } catch (Exception e) {
            return 0;
        }
    }

    private static String orEmpty(String s) {
        return s == null ? "" : s;
    }

    static String first(String src, String regex) {
        if (src == null) return null;
        Matcher m = Pattern.compile(regex).matcher(src);
        return m.find() ? m.group(1) : null;
    }
}
