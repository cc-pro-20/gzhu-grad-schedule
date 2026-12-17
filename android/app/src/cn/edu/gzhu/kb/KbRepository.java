package cn.edu.gzhu.kb;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 课表数据仓库：取数、缓存，以及"会话过期就用保存的凭据重新登录"。
 *
 * 前台（WebShell 处理页面请求）与后台（桌面小组件刷新）共用这一套逻辑。
 *
 * 关于依赖边界：Http / School / KbModel / Des / Json 都不依赖 Android API，
 * 因此可以在桌面 JVM 上直接回归测试（见 test/AndroidLogicTest.java）。
 * 只有 EncryptedPrefs / FileKbStore 这两个"存储实现"是 Android 相关的。
 */
public final class KbRepository {

    private static final String TAG = "KbRepo";
    private static final String CACHE_FILE = "kb.dat";

    private final Context ctx;
    private final CredentialStore cred;
    private final KbStore cookies;

    /** 本进程内复用的登录会话 */
    private School session;
    private List<Map<String, Object>> termsCache;

    /** 异步登录的进度与结果，供页面轮询 */
    private final LoginState loginState = new LoginState();

    /** 最近一次登录/会话恢复失败的原因，空串表示正常（供 /api/saved 上报） */
    private volatile String lastAuthError = "";

    /**
     * 被学校安全设备限流后的冷却截止时间（毫秒时间戳；0 表示未在冷却）。
     *
     * 2026-12 学校 WAF 开始对高频/非浏览器请求限流：先返回 403 GIF，再直接断连，
     * 并且**继续请求会续期封锁**。所以一旦识别出"被限制"，App 必须主动停手，
     * 不能继续自动登录/重试/刷新小组件，否则越试越久。
     */
    private volatile long blockedUntilMs = 0;
    private static final long BLOCK_COOLDOWN_MS = 60_000L;

    private boolean coolingDown() {
        return System.currentTimeMillis() < blockedUntilMs;
    }

    private String cooldownMsg() {
        long sec = Math.max(1, (blockedUntilMs - System.currentTimeMillis()) / 1000);
        return "刚被学校系统限流，请 " + sec + " 秒后再试";
    }

    /** 判断一条错误信息是不是"被学校限制了访问"，是则进入冷却 */
    private void noteBlocked(String msg) {
        if (msg != null && (msg.contains("限制") || msg.contains("频繁"))) {
            blockedUntilMs = System.currentTimeMillis() + BLOCK_COOLDOWN_MS;
            Diag.d("进入登录冷却（" + (BLOCK_COOLDOWN_MS / 1000) + " 秒）: " + msg);
        }
    }

    public KbRepository(Context ctx, CredentialStore cred, KbStore cookies) {
        this.ctx = ctx == null ? null : ctx.getApplicationContext();
        this.cred = cred;
        this.cookies = cookies;
        // 让后续所有 Set-Cookie 自动落盘（后台刷新进程同样生效）
        Http.Jar.setStore(cookies);
    }

    public String userName() {
        return cred.username();
    }

    public boolean hasCredentials() {
        return !cred.username().isEmpty() && cred.hasPassword();
    }

    /** 只问"存过密码没有"，不看学号（登录页据此决定是否给"一键重登"） */
    public boolean hasSavedPassword() {
        return cred.hasPassword();
    }

    /** 上一次凭据保存/读取失败的原因；空串表示没问题 */
    public String lastCredError() {
        return cred.lastError();
    }

    /**
     * 上一次登录失败 / 会话恢复失败的原因，供页面展示。
     *
     * 用户报"经常要手动登录"，但从界面上完全看不出是密码没存住、Keystore 不可用，
     * 还是会话过期后自动重登失败。把这个原因报到 /api/saved，登录页就能直说。
     */
    public String lastAuthError() {
        return lastAuthError;
    }

    public void noteAuthError(String msg) {
        lastAuthError = msg == null ? "" : msg;
    }

    // ------------------------------------------------------------ 凭据

    /**
     * 保存凭据。
     *
     * @return 是否真的存住了（保存后会读回校验）。用户勾了"记住密码"却没存住时，
     *         调用方要能知道并提示，而不是让他在下次打开时莫名其妙地重输一遍。
     */
    public boolean saveCredentials(String user, String password) {
        cred.save(user, password);
        boolean ok = cred.hasPassword() && !cred.password().isEmpty();
        if (!ok) Log.w(TAG, "凭据保存失败: " + cred.lastError());
        return ok;
    }

    public void clearCredentials() {
        cred.clearPassword();
    }

    // ------------------------------------------------------------ 会话

    /** 是否已有可用会话（内存里的，或从落盘 cookie 恢复出来的） */
    public synchronized boolean hasSession() {
        if (session != null && session.hasSession()) return true;
        School restored = new School(cred.username(), cred.username(), cookies.load());
        if (restored.hasSession()) {
            session = restored;
            return true;
        }
        return false;
    }

    /** 用给定凭据登录 */
    public synchronized Map<String, Object> login(String user, String pass) throws Exception {
        School s = new School();
        s.login(user, pass);
        session = s;
        termsCache = null;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", s.userName());
        out.put("username", user);
        return out;
    }

    /**
     * 登录成功后的收尾。
     *
     * 缓存里的课表属于上一个账号，必须清掉，否则桌面小组件会显示别人的课表。
     * 这里只做数据层的清理，不碰 Android 的 AppWidgetManager——WebShell 因此
     * 仍然能在桌面 JVM 上被测试覆盖（见 test/WebShellTest.java）。
     * 刷新小组件由 MainActivity 负责。
     */
    public void onLoginSuccess() {
        clearCache();
    }

    // ------------------------------------------------------------ 异步登录

    /**
     * 发起一次登录，立即返回，不阻塞调用方。
     *
     * 存在的原因：登录桥（@JavascriptInterface）运行在 WebView 的 JavaBridge 线程上，
     * 在那里等网络会把页面 JS 一起卡住；而且 WebView 的请求拦截拿不到 POST 请求体
     * （WebResourceRequest 没有 getInputStream），页面没法直接把密码 POST 给原生。
     * 所以约定：页面调 startLogin 发起，然后轮询 {@link #loginState()} 取结果。
     *
     * @param remember 是否把密码加密存到本机（决定下次能否免登录）
     */
    public synchronized void startLogin(final String user, final String pass, final boolean remember) {
        if (loginState.isRunning()) {
            Log.i(TAG, "已有登录进行中，忽略重复请求");
            return;
        }
        if (coolingDown()) {
            loginState.fail(cooldownMsg());
            return;
        }
        loginState.start(user);
        Thread t = new Thread(() -> {
            try {
                boolean saved = remember && saveCredentials(user, pass);
                if (!remember) clearCredentials();
                Map<String, Object> r = login(user, pass);
                onLoginSuccess();
                lastAuthError = "";
                blockedUntilMs = 0;
                loginState.done(String.valueOf(r.get("name")));
                Log.i(TAG, "登录成功: " + user + (remember && !saved
                    ? "（但密码未存住: " + cred.lastError() + "）" : ""));
            } catch (Exception e) {
                String m = e.getMessage();
                lastAuthError = m == null || m.isEmpty() ? "登录失败，请检查网络" : m;
                noteBlocked(lastAuthError);
                loginState.fail(lastAuthError);
                Log.w(TAG, "登录失败: " + lastAuthError);
            }
        }, "kb-async-login");
        t.setDaemon(true);
        t.start();
    }

    /**
     * 用本机已保存的凭据发起登录（登录页的"用已保存的密码登录"）。
     *
     * 用途：启动时自动登录因为网络抖动失败，或者会话中途过期。这时不必让用户
     * 重新输密码——凭据还在，点一下就能再试。
     */
    public synchronized void startLoginWithSaved() {
        String un = cred.username();
        String pd = cred.password();
        if (un.isEmpty() || pd.isEmpty()) {
            String why = cred.lastError();
            loginState.fail("本机没有可用的已保存密码" + (why.isEmpty() ? "" : "：" + why));
            return;
        }
        startLogin(un, pd, true);
    }

    public LoginState loginState() {
        return loginState;
    }

    /** 确保有可用会话：优先复用，否则用保存的凭据重登 */
    private synchronized School require() throws Exception {
        if (hasSession()) return session;
        String un = cred.username();
        String pd = cred.password();
        if (un.isEmpty() || pd.isEmpty()) {
            String why = cred.lastError();
            throw new School.Fail("尚未保存账号密码，请先登录" + (why.isEmpty() ? "" : "（" + why + "）"), true);
        }
        if (coolingDown()) throw new School.Fail(cooldownMsg(), false);
        School s = new School();
        s.login(un, pd);
        session = s;
        blockedUntilMs = 0;
        return s;
    }

    /**
     * 会话失效后用保存的凭据重登。
     *
     * 这是"经常需要手动登录"的根治点。原先只要 cookie 里还有会话标识，
     * require() 就直接复用——可学校那边的会话是有有效期的，过期后业务接口返回
     * 401，页面收到 401 就跳登录页，用户于是被要求重新输入密码，尽管本机
     * **明明存着**能用的凭据。
     *
     * 现在：业务调用遇到 authFailed 时先清掉旧会话、用保存的凭据重登一次再重试，
     * 只有连凭据都没有或凭据也失效时才真的请用户手动登录。
     */
    private synchronized School relogin(School.Fail cause) throws Exception {
        String un = cred.username();
        String pd = cred.password();
        if (un.isEmpty() || pd.isEmpty()) {
            String why = cred.lastError();
            lastAuthError = "会话已过期，且本机没有可用的已保存密码"
                + (why.isEmpty() ? "" : "（" + why + "）");
            throw cause;
        }
        if (coolingDown()) throw new School.Fail(cooldownMsg(), false);
        Diag.d("会话已失效，用保存的凭据自动重登");
        session = null;
        cookies.clear();
        School s = new School();
        s.login(un, pd);
        session = s;
        blockedUntilMs = 0;
        lastAuthError = "";
        return s;
    }

    // ------------------------------------------------------------ 业务数据

    public synchronized List<Map<String, Object>> terms() throws Exception {
        if (termsCache != null && !termsCache.isEmpty()) return termsCache;
        School school = require();
        try {
            termsCache = school.terms();
        } catch (School.Fail e) {
            if (!e.authFailed) { noteBlocked(e.getMessage()); throw e; }
            termsCache = relogin(e).terms();
        }
        return termsCache;
    }

    public synchronized Map<String, Object> weeks() throws Exception {
        School school = require();
        try {
            return school.weeks();
        } catch (School.Fail e) {
            if (!e.authFailed) { noteBlocked(e.getMessage()); throw e; }
            return relogin(e).weeks();
        }
    }

    /**
     * 取指定周课表（week&lt;=0 表示跟随服务端"当前周"）。
     * 返回结构与 server/server.js 的 /api/kb 完全一致，前端无需区分来源。
     */
    public synchronized Map<String, Object> kb(String term, int week, boolean raw) throws Exception {
        School school = require();
        try {
            return buildKb(school, term, week, raw);
        } catch (School.Fail e) {
            if (!e.authFailed) { noteBlocked(e.getMessage()); throw e; }
            // 整个构建重来一遍，而不是只重试那一个请求：
            // 会话换掉后，前面已经取到的数据（学期/节次）也不该再信任。
            return buildKb(relogin(e), term, week, raw);
        }
    }

    /**
     * 选出要用的学期代码。
     *
     * 默认不能取学期列表的第一个——学期交界时列表第一个可能是**下学期**
     * （如 20262），学校还没给它排课，节次和课程都是空，页面就会显示空课表。
     * 应该用学校"当前周"接口返回的当前学期（XNXQDM）。
     */
    private static String chooseTerm(List<Map<String, Object>> terms, String requested, String current) {
        String req = requested == null ? "" : requested.trim();
        if (!req.isEmpty() && containsTerm(terms, req)) return req;
        if (current != null && !current.isEmpty()
            && (terms.isEmpty() || containsTerm(terms, current))) {
            return current;
        }
        return terms.isEmpty() ? "" : String.valueOf(terms.get(0).get("dm"));
    }

    private static boolean containsTerm(List<Map<String, Object>> terms, String dm) {
        for (Map<String, Object> t : terms) {
            if (dm.equals(String.valueOf(t.get("dm")))) return true;
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> buildKb(School school, String term, int week, boolean raw) throws Exception {
        List<Map<String, Object>> terms = school.terms();
        termsCache = terms;

        Map<String, Object> wk = school.weeks();
        String curTerm = wk.get("xnxqdm") == null ? "" : String.valueOf(wk.get("xnxqdm"));
        String xnxqdm = chooseTerm(terms, term, curTerm);

        String termName = xnxqdm;
        for (Map<String, Object> t : terms) {
            if (xnxqdm.equals(String.valueOf(t.get("dm")))) termName = String.valueOf(t.get("mc"));
        }

        int curWeek = wk.get("zc") == null ? 1 : ((Number) wk.get("zc")).intValue();
        int useWeek = (week >= 1 && week <= 30) ? week : curWeek;

        List<Map<String, Object>> jieci = school.jieci(xnxqdm, school.userId());
        List<Map<String, Object>> courses = school.courses(xnxqdm);

        Map<String, Object> out = new LinkedHashMap<>();
        if (raw) {
            out.put("xnxqdm", xnxqdm);
            out.put("jieci", jieci);
            out.put("courses", courses);
            return out;
        }

        Map<String, Object> grid = KbModel.build(courses, jieci, useWeek);
        List<Object> days = (List<Object>) wk.get("days");

        out.put("xnxqdm", xnxqdm);
        out.put("termName", termName);
        out.put("week", useWeek);
        out.put("curWeek", curWeek);
        out.put("totalWeeks", 30);
        out.put("days", days);
        // 基准日期始终是**本周**的日期（curWeek），不管当前在看第几周。
        // 前端拿它按周差平移算出任意一周的日期——学校接口只给本周日期，
        // 以前这里"不是本周就返回空"，导致切周后日期整排消失。
        out.put("curDays", days);
        out.put("jieci", jieci);
        out.put("flat", grid.get("flat"));
        out.put("rows", grid.get("rows"));
        out.put("totalHeight", grid.get("totalHeight"));
        out.put("grid", grid.get("grid"));
        return out;
    }

    // ------------------------------------------------------------ 缓存（本地离线）

    /**
     * 本地缓存文件 kb.dat 的结构：
     *
     *   ts                 拉取时间（毫秒）
     *   term / termName    当前学期的代码与名称
     *   terms              全部学期列表（供下拉框离线使用）
     *   curWeek / days     拉取时的"当前周"与本周日期
     *   jieci / courses    **原始数据**（节次方案 + 每条课程记录）
     *
     * 关键点：缓存的是**原始课程记录**而不是某一周的成品网格。
     * 有了原始数据，任意周次都能在本地用 KbModel.build 算出来，
     * 于是切上一周/下一周、切学期（同一学期）都不必联网。
     * 早期版本缓存的是成品数据（只有 data 字段），那种格式没法离线切周次，
     * 检测到就当作没有缓存，重新联网取一次。
     */

    public Map<String, Object> loadCache() {
        if (ctx == null) return null;
        File f = new File(ctx.getFilesDir(), CACHE_FILE);
        if (!f.exists()) return null;
        FileInputStream in = null;
        try {
            in = new FileInputStream(f);
            byte[] buf = new byte[(int) Math.min(f.length(), 2 * 1024 * 1024)];
            int n = in.read(buf);
            if (n <= 0) return null;
            return Json.parseObject(new String(buf, 0, n, StandardCharsets.UTF_8));
        } catch (Exception e) {
            return null;
        } finally {
            close(in);
        }
    }

    /** 新版缓存结构：含原始 courses 与 jieci */
    private static boolean isNewCache(Map<String, Object> c) {
        if (c == null) return false;
        Object courses = c.get("courses");
        Object jieci = c.get("jieci");
        return courses instanceof List && jieci instanceof List && !((List<?>) jieci).isEmpty();
    }

    /**
     * 旧版缓存（build26 及以前）：{ts, data}，data 是某一周的成品课表。
     * 升级到新版后不能直接丢弃——学校系统挂掉时，用户还指望看到上次的课表。
     */
    private static Map<String, Object> legacyData(Map<String, Object> c) {
        if (c == null) return null;
        Map<String, Object> d = Json.obj(c.get("data"));
        if (d == null) return null;
        return d.get("flat") instanceof List ? d : null;
    }

    /** 缓存是否可用（新版原始数据，或旧版成品数据） */
    public boolean hasCache() {
        Map<String, Object> c = loadCache();
        if (c == null) return false;
        return isNewCache(c) || legacyData(c) != null;
    }

    /** 写入缓存（自动打上 ts） */
    public void saveCachePayload(Map<String, Object> payload) {
        if (ctx == null) return;
        try {
            payload.put("ts", System.currentTimeMillis());
            FileOutputStream out = new FileOutputStream(new File(ctx.getFilesDir(), CACHE_FILE));
            out.write(Json.write(payload).getBytes(StandardCharsets.UTF_8));
            out.flush();
            close(out);
        } catch (Exception e) {
            Log.w(TAG, "写缓存失败: " + e.getMessage());
        }
    }

    /**
     * 离线：用缓存的原始数据算出指定周次的课表（结构与 /api/kb 完全一致）。
     *
     * @param term 指定学期；为空则用缓存里的学期；与缓存学期不同则返回 null
     *             （那种情况需要联网单独拉那个学期）。
     * @return null 表示没有缓存或学期不匹配，需要联网
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> cachedKb(String term, int week) {
        Map<String, Object> c = loadCache();
        if (c == null) return null;
        if (!isNewCache(c)) {
            // 旧版缓存：只有某一周的成品，能显示就显示；切到别的周次仍需联网
            Map<String, Object> d = legacyData(c);
            if (d == null) return null;
            String dx = d.get("xnxqdm") == null ? "" : String.valueOf(d.get("xnxqdm"));
            if (term != null && !term.isEmpty() && !term.equals(dx)) return null;
            int dweek = School.num(d.get("week"));
            int dcur = School.num(d.get("curWeek"));
            // 旧缓存只有那一周：请求当前周或同一周时照常显示（哪怕当时看的是别的周）；
            // 请求其他周次才需要联网
            if (week >= 1 && week != dweek && week != dcur) return null;
            Map<String, Object> out = new LinkedHashMap<>(d);
            out.put("cached", true);
            out.put("legacy", true);
            out.put("updatedAt", longOf(c.get("ts")));
            return out;
        }
        String cachedTerm = c.get("term") == null ? "" : String.valueOf(c.get("term"));
        if (term != null && !term.isEmpty() && !term.equals(cachedTerm)) return null;

        List<Map<String, Object>> jieci = (List<Map<String, Object>>) (List<?>) c.get("jieci");
        List<Map<String, Object>> courses = (List<Map<String, Object>>) (List<?>) c.get("courses");
        int curWeek = School.num(c.get("curWeek"));
        if (curWeek <= 0) curWeek = 1;
        int useWeek = (week >= 1 && week <= 30) ? week : curWeek;

        Map<String, Object> grid = KbModel.build(courses, jieci, useWeek);
        List<Object> days = c.get("days") instanceof List
            ? (List<Object>) c.get("days") : new java.util.ArrayList<Object>();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("xnxqdm", cachedTerm);
        out.put("termName", c.get("termName") == null ? cachedTerm : String.valueOf(c.get("termName")));
        out.put("week", useWeek);
        out.put("curWeek", curWeek);
        out.put("totalWeeks", 30);
        out.put("days", days);
        out.put("curDays", days);
        out.put("jieci", jieci);
        out.put("flat", grid.get("flat"));
        out.put("rows", grid.get("rows"));
        out.put("totalHeight", grid.get("totalHeight"));
        out.put("grid", grid.get("grid"));
        out.put("cached", true);
        out.put("updatedAt", longOf(c.get("ts")));
        return out;
    }

    /** 离线：学期列表（没有缓存返回 null） */
    @SuppressWarnings("unchecked")
    public Map<String, Object> cachedTerms() {
        Map<String, Object> c = loadCache();
        if (c == null) return null;
        // 缓存里没有任何可用课表（比如曾经误缓存了空的下学期）→ 视为无缓存，
        // 让上层重新联网按"当前学期"拉一次
        if (!isNewCache(c) && legacyData(c) == null) return null;
        Object terms = c.get("terms");
        Map<String, Object> out = new LinkedHashMap<>();
        if (terms instanceof List) {
            out.put("terms", terms);
            // 缓存里记录的当前学期：前端优先选它，否则会退回 terms[0] 导致
            // 和缓存不一致（换过学期的情况下会触发一次不必要的联网）
            out.put("currentTerm", c.get("term") == null ? "" : String.valueOf(c.get("term")));
            out.put("cached", true);
            out.put("updatedAt", longOf(c.get("ts")));
            return out;
        }
        // 旧版缓存没有学期列表：用课表里记的学期合成一项，至少能显示出课表
        Map<String, Object> d = legacyData(c);
        if (d == null) return null;
        String dm = d.get("xnxqdm") == null ? "" : String.valueOf(d.get("xnxqdm"));
        String mc = d.get("termName") == null ? dm : String.valueOf(d.get("termName"));
        List<Object> one = new java.util.ArrayList<>();
        one.add(Json.m("dm", dm, "mc", mc));
        out.put("terms", one);
        out.put("currentTerm", dm);
        out.put("cached", true);
        out.put("legacy", true);
        out.put("updatedAt", longOf(c.get("ts")));
        return out;
    }

    /** 离线：当前周信息（没有缓存返回 null） */
    public Map<String, Object> cachedWeeks() {
        Map<String, Object> c = loadCache();
        if (c == null) return null;
        if (isNewCache(c)) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("zc", School.num(c.get("curWeek")));
            out.put("xnxqdm", c.get("term") == null ? "" : String.valueOf(c.get("term")));
            out.put("days", c.get("days"));
            out.put("cached", true);
            out.put("updatedAt", longOf(c.get("ts")));
            return out;
        }
        // 旧版缓存：当前周/日期在成品的 data 里
        Map<String, Object> d = legacyData(c);
        if (d == null) return null;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("zc", School.num(d.get("curWeek")));
        out.put("xnxqdm", d.get("xnxqdm") == null ? "" : String.valueOf(d.get("xnxqdm")));
        out.put("days", d.get("curDays") != null ? d.get("curDays") : d.get("days"));
        out.put("cached", true);
        out.put("legacy", true);
        out.put("updatedAt", longOf(c.get("ts")));
        return out;
    }

    /**
     * 联网拉取全部原始数据并写入缓存。**这是唯一会为课表联网的方法**，
     * 只在用户点「更新」、首次没有缓存、或切换了另一个学期时调用。
     *
     * @param term 学期代码；为空则取第一个学期
     */
    public synchronized Map<String, Object> refreshCache(String term) throws Exception {
        School school = require();
        Map<String, Object> payload;
        try {
            payload = fetchCachePayload(school, term);
        } catch (School.Fail e) {
            if (!e.authFailed) { noteBlocked(e.getMessage()); throw e; }
            payload = fetchCachePayload(relogin(e), term);
        }
        saveCachePayload(payload);
        blockedUntilMs = 0;
        return payload;
    }

    private Map<String, Object> fetchCachePayload(School school, String term) throws Exception {
        List<Map<String, Object>> terms = school.terms();
        termsCache = terms;

        Map<String, Object> wk = school.weeks();
        String curTerm = wk.get("xnxqdm") == null ? "" : String.valueOf(wk.get("xnxqdm"));
        String xnxqdm = chooseTerm(terms, term, curTerm);

        String termName = xnxqdm;
        for (Map<String, Object> t : terms) {
            if (xnxqdm.equals(String.valueOf(t.get("dm")))) termName = String.valueOf(t.get("mc"));
        }

        int curWeek = wk.get("zc") == null ? 1 : ((Number) wk.get("zc")).intValue();
        List<Map<String, Object>> jieci = school.jieci(xnxqdm, school.userId());
        List<Map<String, Object>> courses = school.courses(xnxqdm);

        Map<String, Object> c = new LinkedHashMap<>();
        c.put("term", xnxqdm);
        c.put("termName", termName);
        c.put("terms", terms);
        c.put("curWeek", curWeek);
        c.put("days", wk.get("days"));
        c.put("jieci", jieci);
        c.put("courses", courses);
        return c;
    }

    private static long longOf(Object o) {
        return o instanceof Number ? ((Number) o).longValue() : 0L;
    }

    /** 缓存是否属于今天（跨天"当前周"可能变化；现在只作提示用） */
    public boolean cacheIsFreshToday() {
        Map<String, Object> c = loadCache();
        if (c == null) return false;
        long ts = longOf(c.get("ts"));
        if (ts <= 0) return false;
        return day(System.currentTimeMillis()).equals(day(ts));
    }

    private static String day(long millis) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date(millis));
    }

    public void clearCache() {
        if (ctx == null) return;
        try {
            File f = new File(ctx.getFilesDir(), CACHE_FILE);
            if (f.exists()) f.delete();
        } catch (Exception ignored) {}
    }

    /** 退出登录：清凭据、会话、缓存 */
    public synchronized void logout() {
        School s = session;
        session = null;
        termsCache = null;
        cred.clearPassword();
        cookies.clear();
        clearCache();
        try {
            Http.getRetry(School.CAS_HOST + "/cas/logout",
                s == null ? new Http.Jar() : s.jar(), new LinkedHashMap<String, String>());
        } catch (Exception ignored) {}
    }

    private static void close(java.io.Closeable c) {
        if (c != null) try { c.close(); } catch (Exception ignored) {}
    }
}
