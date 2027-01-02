// 只有带标记的 API 页面会读取公开快照。访问文档不会调用被检测的服务。
(() => {
  "use strict";
  const root = document.querySelector("[data-api-status]");
  if (!root) return;
  const overview = root.dataset.apiStatus === "overview";
  const sources = [
    "https://raw.githubusercontent.com/JUKOMU/JMComic-Api-Java/api-status-data/status.json",
    "https://jukomu.github.io/JMComic-Api-Java/status.json",
  ];
  const clients = { api: "API", html: "HTML" };
  const labels = {
    ok: "正常", degraded: "降级", pending: "待确认", failed: "异常",
    restricted: "访问受限", client_restricted: "受限跳过", sample: "样本失效",
    dependency: "前置缺失", profile_empty: "资料为空", skipped: "未检测", stale: "已过期",
  };
  const reasons = {
    ok: "返回数据通过校验", invalid: "返回值缺少必要数据", parse: "响应解析失败",
    network: "网络请求失败", response: "服务返回错误", sample: "没有可用的检测样本",
    dependency: "前置查询未取得有效数据", restricted: "拒绝访问、限流或需要人机验证",
    client_restricted: "该客户端已因访问限制停止，本方法未发起请求",
    profile_empty: "接口返回的可编辑资料均为空，无法判断资料是否完整",
    initialization: "客户端初始化未完成", budget: "本轮达到检测时限", runner: "检测程序未完成",
    credentials: "未配置检测账号", login_failed: "登录未成功，跳过账号查询",
    login_rejected: "服务未接受登录请求", auth: "需要有效的登录会话",
  };
  const reviews = {
    python: "Python HTML 客户端查询通过", page: "目标网页可读，页面校验通过",
    failed: "辅助复核未通过", restricted: "复核时访问受限", unavailable: "辅助复核未完成",
    auth: "复核时未能确认登录状态", budget: "辅助复核达到时限",
  };
  const clock = new Intl.DateTimeFormat("zh-CN", {
    timeZone: "Asia/Shanghai", year: "numeric", month: "2-digit", day: "2-digit",
    hour: "2-digit", minute: "2-digit", second: "2-digit", hourCycle: "h23",
  });
  const time = iso => iso ? clock.format(new Date(iso)) : "暂无记录";
  const period = minutes => minutes < 60 ? minutes + " 分钟" : minutes / 60 + " 小时";
  // 旧快照也有调用耗时，可据此区分收到限制响应的请求与后续跳过的查询。
  const outcome = item => item.outcome === "restricted" && item.latencyMs == null
    ? "client_restricted" : item.outcome;
  function state(item, row) {
    if (Date.now() - Date.parse(item.checkedAt) > row.interval * 180000) return "stale";
    const reason = outcome(item);
    return ["client_restricted", "sample", "dependency"].includes(reason) ? reason : item.status;
  }
  const latency = item => item.latencyMs == null ? "未发起调用" : item.latencyMs + " ms";

  function node(tag, text, className) {
    const element = document.createElement(tag);
    if (text != null) element.textContent = text;
    if (className) element.className = className;
    return element;
  }

  const note = root.querySelector("[role=status]") || node("p", "", "jm-status-note");
  note.setAttribute("role", "status");
  const panel = node("div");
  const dialog = node("dialog", null, "jm-status-dialog");
  dialog.setAttribute("aria-labelledby", "jm-detail-title");
  root.append(note, panel, dialog);
  let snapshot;

  function showDetails(name, client, row) {
    const item = row[client];
    const heading = node("h3", name + "()");
    heading.id = "jm-detail-title";
    const fields = node("dl");
    const details = [
      ["客户端", clients[client] + " · " + labels[state(item, row)]],
      ["检测提交", "master@" + item.commit.slice(0, 7)],
      ["检测时间", time(item.checkedAt)],
      ["检测周期", period(row.interval)],
      ["Java 结果", reasons[outcome(item)]],
      ["调用耗时", latency(item)],
      ["上次成功", time(item.lastSuccessAt)],
    ];
    if (item.failures) details.push(["连续失败", item.failures + " 轮"]);
    if (item.review) details.push(["辅助复核", reviews[item.review]]);
    for (const [key, value] of details) fields.append(node("dt", key), node("dd", value));
    const close = node("button", "关闭", "jm-status-action");
    close.type = "button";
    close.addEventListener("click", () => dialog.close());
    dialog.replaceChildren(heading, fields, close);
    dialog.showModal();
  }

  function badge(name, client, row) {
    const item = row[client];
    if (!item) return node("span", "不支持", "jm-status-muted");
    const status = state(item, row);
    const button = node("button", labels[status], "jm-status-badge");
    button.type = "button";
    button.dataset.state = status;
    button.setAttribute("aria-haspopup", "dialog");
    button.setAttribute("aria-label", name + " · " + clients[client] + " · " + labels[status] + "，查看详情");
    button.title = time(item.checkedAt) + " · " + reasons[outcome(item)];
    if (overview && item.latencyMs != null && status !== "stale") {
      button.append(node("small", latency(item)));
    }
    button.addEventListener("click", () => showDetails(name, client, row));
    return button;
  }

  // 只扩展方法表格。找不到新方法的观测记录时，保留原有签名和说明。
  function renderReference() {
    for (const table of root.closest("article").querySelectorAll("table")) {
      const head = table.tHead?.rows[0];
      if (head?.cells[0]?.textContent.trim() !== "方法") continue;
      const first = !table.hasAttribute("data-jm-methods");
      if (first) {
        table.setAttribute("data-jm-methods", "");
        head.append(node("th", "API"), node("th", "HTML"));
      }
      for (const tr of table.tBodies[0].rows) {
        const name = tr.cells[0].querySelector("code")?.textContent.split("(")[0];
        tr.querySelectorAll(".jm-status-cell").forEach(cell => cell.remove());
        if (name === "getAlbumDownloadInfo") {
          tr.append(node("td", "需人工验证", "jm-status-cell jm-status-muted"),
            node("td", "不支持", "jm-status-cell jm-status-muted"));
          continue;
        }
        const row = snapshot.methods[name];
        if (!row) {
          const skip = node("td", "不自动检测", "jm-status-cell jm-status-muted");
          skip.colSpan = 2;
          tr.append(skip);
          continue;
        }
        for (const client of Object.keys(clients)) {
          const cell = node("td", null, "jm-status-cell");
          cell.append(badge(name, client, row));
          tr.append(cell);
        }
      }
    }
  }

  function selector(title, all, options) {
    const label = node("label", title);
    const control = node("select");
    control.append(new Option(all, ""));
    for (const [key, value] of Object.entries(options)) control.append(new Option(value, key));
    control.addEventListener("change", renderTable);
    label.append(control);
    filters.append(label);
    return control;
  }

  const totals = node("div", null, "jm-status-totals");
  const filters = node("div", null, "jm-status-filters");
  const results = node("div", null, "jm-status-results");
  let byClient, byState, byGroup;

  function renderOverview() {
    const rows = Object.values(snapshot.methods);
    if (!filters.children.length) {
      const groups = Object.fromEntries(rows.map(row => [row.group, row.group]));
      byClient = selector("客户端", "全部客户端", clients);
      byState = selector("状态", "全部状态", labels);
      byGroup = selector("功能", "全部功能", groups);
      panel.append(totals, filters, results);
    }
    totals.replaceChildren();
    for (const [client, title] of Object.entries(clients)) {
      const supported = rows.filter(row => row[client]);
      const good = supported.filter(row => state(row[client], row) === "ok").length;
      const box = node("div", null, "jm-status-total");
      box.append(node("strong", title), node("span", good + " / " + supported.length + " 正常"));
      const bar = node("div", null, "jm-status-bar");
      bar.setAttribute("aria-hidden", "true");
      const legend = node("div", null, "jm-status-legend");
      for (const [key, value] of Object.entries(labels)) {
        const count = supported.filter(row => state(row[client], row) === key).length;
        if (!count) continue;
        const segment = node("span");
        segment.dataset.state = key;
        segment.style.flexGrow = count;
        bar.append(segment);
        const text = node("span", value + " " + count);
        text.dataset.state = key;
        legend.append(text);
      }
      box.append(bar, legend);
      if (snapshot.clientStops?.[client] === "restricted") {
        box.append(node("span", "本轮站点访问受限，已停止后续查询。", "jm-status-stop"));
      }
      totals.append(box);
    }
    renderTable();
  }

  function renderTable() {
    const selected = byClient.value ? [byClient.value] : Object.keys(clients);
    const table = node("table");
    const header = table.createTHead().insertRow();
    header.append(node("th", "方法"));
    for (const client of selected) header.append(node("th", clients[client]));
    const body = table.createTBody();
    for (const [name, row] of Object.entries(snapshot.methods)) {
      if (byGroup.value && byGroup.value !== row.group) continue;
      if (!selected.some(key => row[key] && (!byState.value || state(row[key], row) === byState.value))) continue;
      const tr = body.insertRow();
      tr.insertCell().append(node("code", name + "()"), node("small", row.group + " · 每 " + period(row.interval)));
      for (const client of selected) {
        const cell = tr.insertCell();
        cell.append(badge(name, client, row));
        if (row[client]) cell.append(node("small", time(row[client].checkedAt)));
      }
    }
    results.replaceChildren(body.rows.length ? table : node("p", "没有符合条件的接口。"));
  }

  async function load() {
    for (const url of sources) {
      const controller = new AbortController();
      const timer = setTimeout(() => controller.abort(), 7000);
      try {
        const response = await fetch(url, {
          cache: "no-cache", credentials: "omit", referrerPolicy: "no-referrer", signal: controller.signal,
        });
        if (!response.ok) continue;
        const data = await response.json();
        if (data.schemaVersion === 1 && data.methods && typeof data.commit === "string" &&
            Number.isFinite(Date.parse(data.startedAt))) return data;
      } catch (error) {
        if (!(error instanceof TypeError || error instanceof SyntaxError || error.name === "AbortError")) throw error;
      } finally {
        clearTimeout(timer);
      }
    }
  }

  async function refresh() {
    const data = await load();
    if (data && (!snapshot || data.runId >= snapshot.runId)) {
      // 早期快照曾将需要人工验证码的整包下载信息计入自动检测总数。
      delete data.methods.getAlbumDownloadInfo;
      snapshot = data;
    }
    if (!snapshot) {
      note.textContent = "暂时无法获取检测数据。接口说明仍可正常阅读。";
      return;
    }
    const prefix = !data ? "更新失败，保留上次结果。 " : "";
    note.textContent = prefix + snapshot.version + " · master@" + snapshot.commit.slice(0, 7)
      + " · 本轮开始于 " + time(snapshot.startedAt) + "（北京时间）";
    if (overview) renderOverview();
    else renderReference();
  }

  refresh();
  // 长时间打开文档时重新计算过期状态，只读取公开快照。
  setInterval(() => {
    if (!document.hidden && !dialog.open) refresh();
  }, 5 * 60 * 1000);
})();
