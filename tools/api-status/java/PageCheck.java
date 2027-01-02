import com.google.gson.Gson;
import io.github.jukomu.jmcomic.core.parser.HtmlParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** 复用 SDK 校验 Python 读取的网页，仅通过私有管道返回后续只读查询需要的参数。 */
public final class PageCheck {
    public static void main(String[] args) throws IOException {
        String html = new String(System.in.readAllBytes(), StandardCharsets.UTF_8);
        String method = args[0];
        String id = args[1];
        Map<String, String> samples = new HashMap<>();
        boolean valid = switch (method) {
            case "getComicRead" -> id.equals(HtmlParser.parseComicRead(html).id());
            case "getCategoriesList" -> !HtmlParser.parseCategoryMenu(html).isEmpty();
            case "getPromote" -> {
                var promotions = HtmlParser.parsePromote(html);
                promotions.stream().filter(Checks::htmlPromotion).findFirst()
                        .ifPresent(item -> samples.put("promotion", item.filterVal()));
                yield !promotions.isEmpty();
            }
            case "getPromoteList" -> Checks.albumPage("serialization".equals(id)
                    ? HtmlParser.parseSerializationPage(html) : HtmlParser.parseSearchPage(html, 1));
            case "getNovelList", "searchNovels" -> {
                var novels = HtmlParser.parseNovelPage(html).list();
                if (novels.isEmpty() || !Checks.id(novels.get(0).id())) yield false;
                if ("getNovelList".equals(method)) samples.put("novel", novels.get(0).id());
                yield true;
            }
            case "getNovelDetail" -> {
                var detail = HtmlParser.parseNovelDetail(html, id, args[2]);
                String chapter = Checks.publicChapter(detail);
                if (chapter != null) samples.put("chapter", chapter);
                yield Checks.text(detail.name());
            }
            case "getNovelChapter" -> Checks.text(HtmlParser.parseNovelChapter(html, id, args[2]).contentText());
            case "getCreatorAuthors" -> {
                var authors = HtmlParser.parseCreatorAuthors(html).items();
                if (authors.isEmpty() || !Checks.id(authors.get(0).id())) yield false;
                samples.put("creator", authors.get(0).id());
                yield true;
            }
            case "getCreatorWorks" -> {
                var works = HtmlParser.parseCreatorWorks(html).items();
                if (works.isEmpty() || !Checks.id(works.get(0).id())) yield false;
                samples.put("work", works.get(0).id());
                yield true;
            }
            case "getCreatorAuthorWorks" -> Checks.text(HtmlParser.parseCreatorAuthorWorks(html, id, 1).authorName());
            case "getCreatorWorkInfo" -> Checks.text(HtmlParser.parseCreatorWorkInfo(html, id).workTitle());
            case "getCreatorWorkDetail" -> {
                var work = HtmlParser.parseCreatorWorkDetail(html, id);
                yield id.equals(work.id()) && (Checks.text(work.content()) || Checks.populated(work.images()));
            }
            case "getUserProfile" -> Checks.text(HtmlParser.parseUserProfile(html).username());
            case "getNovelFavorites" -> HtmlParser.parseNovelFavoritePage(html, 1).content() != null;
            case "getTagsBlock" -> HtmlParser.parseTagBlockStatus(html).tagList() != null;
            case "getAlbumSertracking" -> HtmlParser.parseTrackingPage(html).item() != null;
            case "getTasks" -> HtmlParser.parseTaskPage(html, "coin", 1).items() != null;
            case "getDailyCheckInOptions" -> {
                var options = HtmlParser.parseDailyCheckInOptions(html);
                if (options.isEmpty()) yield false;
                samples.put("year", options.get(0).title());
                yield true;
            }
            case "filterDailyCheckInList" -> HtmlParser.parseDailyCheckInMonths(html, id) != null;
            default -> throw new IllegalArgumentException("Unknown HTML check");
        };
        if (!valid) System.exit(1);
        System.out.println(new Gson().toJson(samples));
    }
}
