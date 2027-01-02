import io.github.jukomu.jmcomic.api.exception.AlbumNotFoundException;
import io.github.jukomu.jmcomic.api.exception.NetworkException;
import io.github.jukomu.jmcomic.core.parser.ApiParser;

/** 不创建客户端，通过本地回执核对同一轮候选样本的选择和资料判定。 */
public final class StatusProbeTest {
    public static void main(String[] args) {
        StatusProbe probe = new StatusProbe();
        probe.candidate("getAlbum", "1", () -> {
            throw new AlbumNotFoundException("1");
        }, value -> true);
        expect("sample".equals(probe.results.get("getAlbum").outcome()), "首个样本不存在");

        probe.candidate("getAlbum", "2", () -> "2", "2"::equals);
        StatusProbe.Result success = probe.results.get("getAlbum");
        expect("ok".equals(success.outcome()), "第二个样本应能恢复正常");
        probe.candidate("getAlbum", "3", () -> {
            throw new NetworkException("offline");
        }, value -> true);
        expect(probe.results.get("getAlbum") == success, "后续目录请求不能覆盖已成功的详情");
        expect("2".equals(probe.samples.get("getAlbum")), "复核样本应与保留的结果一致");

        probe.candidate("getComments", "1", () -> {
            throw new NetworkException("offline");
        }, value -> true);
        probe.candidate("getComments", "2", () -> {
            throw new AlbumNotFoundException("2");
        }, value -> true);
        expect("network".equals(probe.results.get("getComments").outcome()), "资源缺失不能掩盖网络异常");
        expect("1".equals(probe.samples.get("getComments")), "评论与详情应分别选择复核样本");

        expect(Checks.hasProfileData(ApiParser.parseUserProfile("{\"nickName\":\"测试\"}")),
                "移动端资料允许缺少用户名和邮箱");
        expect(Checks.hasProfileData(ApiParser.parseUserProfile("{\"city\":\"测试\"}")),
                "资料判定不依赖特定的可编辑字段");
        expect(!Checks.hasProfileData(ApiParser.parseUserProfile("{}")), "空资料不能作为接口成功的依据");
    }

    private static void expect(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
