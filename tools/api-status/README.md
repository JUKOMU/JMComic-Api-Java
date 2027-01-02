# API 可用性检测

[`API status`](../../.github/workflows/api-status.yml) 在 `master` 上运行，使用当前提交的 Java 17 SDK。检测代码独立编译，不进入 SDK 的发布包。文档展示的是该运行环境的实际观测结果。

## 启用

1. 将工作流、检测程序和文档一起合入 `master`。仓库应允许 Actions 的 `GITHUB_TOKEN` 写入 `api-status-data`。无需预建统计分支。
2. 如需检测登录和账号查询，在仓库 **Settings → Secrets and variables → Actions → Secrets** 中配置专用测试账号的 `JM_USERNAME` 和 `JM_PASSWORD`。没有凭据时，公开查询照常执行。
3. 等待下一次定时任务，或在 **Actions → API status → Run workflow** 选择 `master` 手动全量检测。手动运行会实际访问上游，并写入一轮记录。

Read the Docs 按原配置构建。文档优先读取 [统计分支的公开快照](https://raw.githubusercontent.com/JUKOMU/JMComic-Api-Java/api-status-data/status.json)。如需备用地址，可在 **Settings → Pages** 选择 GitHub Actions 发布源，并添加仓库变量 `API_STATUS_PAGES=true`。这会将仓库的 Pages 站点发布为仅包含 `status.json` 的站点，已有其他站点时请保留默认设置。

## 检测周期与边界

| 周期 | 检测范围 |
| --- | --- |
| 30 分钟 | 漫画、漫画评论、搜索、发现和小说查询 |
| 2 小时 | 登录、个人资料、收藏、屏蔽标签、浏览历史、通知、追踪、任务、签到状态与历史 |
| 6 小时 | 分类树、固定图片、创作者与作品查询 |

每小时第 7、37 分钟触发。首次运行和手动运行覆盖全部分组。低频组按 UTC 整点时间段决定是否到期，延迟或中断后只执行当前时段的检测，不补造缺失样本。写操作、已弃用方法和下载任务管理不参与检测。

API 客户端自动检测 40 个方法，HTML 客户端自动检测 36 个方法。每种客户端独立运行，先匿名读取公开数据，再登录查询账号相关数据。网页书库可能要求登录，有账号时复用本轮网页会话。登录失败不计为其他方法的故障。

- 漫画依次选用 `295852`、`1064000`、`628439`。从目录取首章，详情、评论、阅读数据和章节详情各自保留首次成功结果及该次调用耗时。所有样本都未通过时，实际请求错误优先于资源缺失。同一方法每轮只计一次。
- `fetchImageBytes` 使用 JQ-Viewer 测速样本的固定图片地址。CDN 访问受限只影响图片检测。整包下载信息 `getAlbumDownloadInfo` 要求人工验证码，不发起定时请求。
- 移动端资料查询不依赖用户名和邮箱，任一可编辑资料字段非空即可确认。全部为空时记为 `profile_empty`，无法判断是否为未填写资料的账号。网页端仍检查表单用户名。

HTML 客户端出现网络、响应、解析或数据校验错误时，才会请求 Python 辅助复核。同类方法优先使用固定版本的 `jmcomic`，其他查询使用 `get_jm_html()` 和已有的 Java `HtmlParser` 检查页面。若复合查询只检查了入口页，结果仅代表该页可读。两个实现独立登录，复核不接收 Java 会话。明确拒绝登录时不再次尝试，出现访问验证或限流时停止该客户端的后续检测。

## 统计分支

首次归档从空的孤立分支开始。每轮以读取快照时的提交为基础，普通推送一次。归档冲突时任务失败，不覆盖其他提交。重复执行已归档的 GitHub 运行 ID 不再次计数。检测任务只有读取仓库的权限，归档任务只接收两份公开数据，不接收账号凭据。

| 文件 | 内容 |
| --- | --- |
| `status.json` | 供网页读取的最新快照，按方法和客户端保留最近观测、上次成功时间及连续失败次数 |
| `history/YYYY-MM/YYYY-MM-DD.jsonl` | 以本轮开始时的北京时间分日，每行一轮，只记录本轮安排的检测项 |

两份文件的 `schemaVersion` 为 1，`runId` 为 GitHub 运行 ID，`version` 来自根 POM，`commit` 为实际检测提交。时间字段使用 UTC。快照中的低频项目保留自己的 `checkedAt` 和 `commit`。历史记录的 `results.api` 和 `results.html` 分别以方法名为键。

- `outcome` 表示 Java 原生结果。只有 `ok` 更新上次成功时间。网络、响应、解析和业务数据校验失败分别记为 `network`、`response`、`parse` 和 `invalid`。
- `latencyMs` 仅记录实际调用耗时。可选的 `review` 字段中，`python` 表示同类查询通过，`page` 表示入口页检查通过。两者都不会覆盖原生失败。
- `clientStops` 只记录本轮各客户端的中止原因。`restricted` 表示收到访问限制，`client_restricted` 表示后续请求未发出。读取旧记录时，无 `latencyMs` 的 `restricted` 同样表示跳过。`sample` 和 `dependency` 分别表示样本失效和前置查询缺少有效数据。
- 未执行、样本缺失、登录条件不满足、访问受限和检测环境故障不计入接口失败。后续统计 Java 可用率时，分母取 `ok` 和上述四类失败的总数，分子只取 `ok`。不要用快照重复统计未到期项。
- 跨过三个检测周期的旧记录不延续连续失败计数。网页按各方法的周期计算过期状态。

历史分支公开可见。不得把 SDK 日志、原始响应、URL、账号资料、Cookie、样本 ID 或异常消息加入报告。上轮快照读取失败或版本不兼容时停止发布，保留原有统计。停用工作流不会删除历史，超过展示时限后文档自动标记为已过期。

## 维护

新增检测项时同步更新 `status.py` 的清单、`java/Checks.java` 的调用与断言，以及对应的接口文档。HTML 端有同等只读方法时，在 `python/html_check.py` 补充映射。没有对应方法时，只给已确认的只读路径增加页面检查。

从仓库根目录可单独运行统计逻辑的离线测试，无需配置检测账号或安装辅助复核依赖。

```shell
python -B -m unittest discover -s tools/api-status
```

使用工作流编译步骤生成的 `CLASSPATH`，可在同一 Linux 环境中运行候选样本和资料校验的离线用例。

```shell
javac --release 17 -encoding UTF-8 -cp "$CLASSPATH" -d "$RUNNER_TEMP/probe" tools/api-status/src/test/java/StatusProbeTest.java
java -cp "$CLASSPATH" StatusProbeTest
```
