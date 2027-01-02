import io.github.jukomu.jmcomic.core.parser.HtmlParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** 复核 Python 读取的网页时复用 SDK 解析规则。正文只从管道读取，不写入日志或文件。 */
public final class PageCheck {
    public static void main(String[] args) throws IOException {
        String html = new String(System.in.readAllBytes(), StandardCharsets.UTF_8);
        String method = args[0];
        String id = args[1];
        boolean valid = switch (method) {
            case "getComicRead" -> id.equals(HtmlParser.parseComicRead(html).id());
            case "getCategoriesList" -> !HtmlParser.parseCategoryMenu(html).isEmpty();
            case "getPromote" -> !HtmlParser.parsePromote(html).isEmpty();
            case "getPromoteList" -> Checks.albumPage("serialization".equals(id)
                    ? HtmlParser.parseSerializationPage(html) : HtmlParser.parseSearchPage(html, 1));
            case "getNovelList", "searchNovels" -> !HtmlParser.parseNovelPage(html).list().isEmpty();
            case "getNovelDetail" -> Checks.text(HtmlParser.parseNovelDetail(html, id, args[2]).name());
            case "getNovelChapter" -> Checks.text(HtmlParser.parseNovelChapter(html, id, args[2]).contentText());
            case "getCreatorAuthors" -> !HtmlParser.parseCreatorAuthors(html).items().isEmpty();
            case "getCreatorWorks" -> !HtmlParser.parseCreatorWorks(html).items().isEmpty();
            case "getCreatorAuthorWorks" -> Checks.text(HtmlParser.parseCreatorAuthorWorks(html, id, 1).authorName());
            case "getCreatorWorkInfo" -> Checks.text(HtmlParser.parseCreatorWorkInfo(html, id).workTitle());
            case "getCreatorWorkDetail" -> id.equals(HtmlParser.parseCreatorWorkDetail(html, id).id());
            case "getUserProfile" -> Checks.text(HtmlParser.parseUserProfile(html).username());
            case "getNovelFavorites" -> HtmlParser.parseNovelFavoritePage(html, 1).content() != null;
            case "getTagsBlock" -> HtmlParser.parseTagBlockStatus(html).tagList() != null;
            case "getAlbumSertracking" -> HtmlParser.parseTrackingPage(html).item() != null;
            case "getTasks" -> HtmlParser.parseTaskPage(html, "coin", 1).items() != null;
            case "getDailyCheckInOptions" -> !HtmlParser.parseDailyCheckInOptions(html).isEmpty();
            case "filterDailyCheckInList" -> HtmlParser.parseDailyCheckInMonths(html, id) != null;
            default -> throw new IllegalArgumentException("Unknown HTML check");
        };
        if (!valid) System.exit(1);
    }
}
