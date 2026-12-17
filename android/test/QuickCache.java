import cn.edu.gzhu.kb.KbRepository;
import cn.edu.gzhu.kb.MemoryStores;

import java.util.List;
import java.util.Map;

/** 最小真实探针：只登录一次，验证默认学期选的是当前学期，且缓存能本地算出各周课表。 */
public class QuickCache {
    public static void main(String[] a) throws Exception {
        String u = System.getenv("GZHU_USER"), p = System.getenv("GZHU_PASS");
        if (u == null || p == null) { System.out.println("need GZHU_USER/GZHU_PASS"); return; }
        MemoryStores.Creds creds = new MemoryStores.Creds();
        creds.save(u, p);
        java.io.File dir = new java.io.File("build/quick-cache");
        if (!dir.exists()) dir.mkdirs();
        java.io.File f = new java.io.File(dir, "kb.dat");
        if (f.exists()) f.delete();
        @SuppressWarnings("deprecation")
        android.content.Context ctx = new android.content.Context(dir, new java.io.File("app/assets"));
        KbRepository repo = new KbRepository(ctx, creds, new MemoryStores.Cookies());
        repo.refreshCache(null);   // 联网一次：登录 + 学期/当前周/节次/课程 + 写缓存

        Map<String, Object> kb = repo.cachedKb(null, 0);
        System.out.println("默认学期=" + kb.get("xnxqdm") + " 名称=" + kb.get("termName"));
        System.out.println("当前周=" + kb.get("curWeek") + " 查看周=" + kb.get("week"));
        System.out.println("节次=" + ((List<?>) kb.get("jieci")).size()
            + " 课程块=" + ((List<?>) kb.get("flat")).size());
        Map<String, Object> kb1 = repo.cachedKb(null, 1);
        Map<String, Object> kb2 = repo.cachedKb(null, 2);
        System.out.println("离线算第1周=" + ((List<?>) kb1.get("flat")).size()
            + " 块，第2周=" + ((List<?>) kb2.get("flat")).size() + " 块");
        Map<String, Object> terms = repo.cachedTerms();
        System.out.println("缓存 currentTerm=" + terms.get("currentTerm")
            + " 学期数=" + ((List<?>) terms.get("terms")).size());
    }
}
