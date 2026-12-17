import cn.edu.gzhu.kb.Des;
import cn.edu.gzhu.kb.Http;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * CAS 登录分步诊断（不重试，打印每一步的状态码/长度/耗时）。
 *
 * 用来区分：拿不到登录页（WAF 403 / 连接被断）还是 POST 被拒（无 Location）。
 */
public class CasTrace {

    static final String APP = "https://yjsyxt.gzhu.edu.cn";
    static final String CAS = "https://newcas.gzhu.edu.cn";
    static final String RAW = "/gsapp/sys/yddwdkbapp/*default/index.do";

    public static void main(String[] args) throws Exception {
        String un = System.getenv("GZHU_USER");
        String pd = System.getenv("GZHU_PASS");
        if (un == null || pd == null) { System.out.println("need GZHU_USER/GZHU_PASS"); return; }

        String svc = Http.enc(APP + RAW);
        String loginUrl = CAS + "/cas/login?service=" + svc;
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
        Http.Jar jar = new Http.Jar();

        long t0 = System.currentTimeMillis();
        Http.Resp page;
        try {
            page = Http.get(loginUrl, jar, h);
        } catch (Exception e) {
            System.out.println("GET 登录页 异常: " + e.getClass().getSimpleName() + " " + e.getMessage()
                + "  (" + (System.currentTimeMillis() - t0) + "ms)");
            return;
        }
        System.out.println("GET 登录页: status=" + page.status + " len=" + page.body.length()
            + " (" + (System.currentTimeMillis() - t0) + "ms)");
        String lt = first(page.body, "name=\"lt\"\\s+value=\"([^\"]+)\"");
        String execution = first(page.body, "name=\"execution\"\\s+value=\"([^\"]+)\"");
        System.out.println("  lt=" + (lt == null ? "(无)" : lt.substring(0, Math.min(24, lt.length())))
            + " execution=" + execution);
        if (lt == null) {
            System.out.println("  响应开头: " + page.body.substring(0, Math.min(120, page.body.length()))
                .replaceAll("\\s+", " "));
            return;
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

        long t1 = System.currentTimeMillis();
        Http.Resp posted;
        try {
            posted = Http.post(loginUrl, Http.form(form), jar, h);
        } catch (Exception e) {
            System.out.println("POST 登录 异常: " + e.getClass().getSimpleName() + " " + e.getMessage()
                + "  (" + (System.currentTimeMillis() - t1) + "ms)");
            return;
        }
        String loc = posted.header("location");
        System.out.println("POST 登录: status=" + posted.status + " len=" + posted.body.length()
            + " (" + (System.currentTimeMillis() - t1) + "ms)");
        System.out.println("  Location: " + (loc == null ? "(无)" : loc));
        System.out.println("  cookie 名: " + jar.snapshot().keySet());
        if (loc == null) {
            String err = first(posted.body, "id=\"errmsg\"[^>]*>\\s*([^<]+?)\\s*<");
            System.out.println("  errmsg: " + (err == null ? "(无)" : err));
            String title = first(posted.body, "<title>([^<]*)</title>");
            System.out.println("  title: " + title);
            System.out.println("  响应开头: " + posted.body.substring(0, Math.min(160, posted.body.length()))
                .replaceAll("\\s+", " "));
            return;
        }

        // 跟随 ticket 到应用，最多 6 跳
        String url = loc;
        for (int hop = 1; hop <= 6; hop++) {
            long t2 = System.currentTimeMillis();
            Http.Resp r = Http.get(url, jar, h);
            System.out.println("  跳 " + hop + ": status=" + r.status + " len=" + r.body.length()
                + " (" + (System.currentTimeMillis() - t2) + "ms) url=" + url);
            if (r.status >= 300 && r.status < 400) {
                url = Http.absolute(APP, r.header("location"));
                continue;
            }
            break;
        }
        System.out.println("  cookie 名: " + jar.snapshot().keySet());
        System.out.println("  hasSession(GS_SESSIONID): " + jar.has("GS_SESSIONID"));
    }

    static String first(String s, String re) {
        if (s == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(re).matcher(s);
        return m.find() ? m.group(1) : null;
    }
}
