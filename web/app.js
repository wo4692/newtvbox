/* global TVBoxFilter */
(function () {
  'use strict';

  var F = window.TVBoxFilter;
  var STORAGE = {
    strict: 'ntb.strict',
    configUrl: 'ntb.configUrl',
    prefs: 'ntb.sourcePrefs',
    autoFilter: 'ntb.autoFilter',
    autoFilterAccount: 'ntb.autoFilterAccount'
  };

  var TABS = [
    { id: 'home', label: '猜你喜欢', kind: 'home' },
    { id: 'hot-movie', label: '热门电影', kind: 'hot-movie' },
    { id: 'hot-tv', label: '热播剧集', kind: 'hot-tv' },
    { id: 'filter-movie', label: '电影筛选', kind: 'filter', mediaType: 'movie' },
    { id: 'filter-tv', label: '电视筛选', kind: 'filter', mediaType: 'tv' },
    { id: 'rank-movie', label: '电影榜单', kind: 'rank', mediaType: 'movie' },
    { id: 'rank-tv', label: '电视剧榜单', kind: 'rank', mediaType: 'tv' },
    { id: 'search', label: '搜索', kind: 'search' }
  ];

  var GENRES = [
    '动作', '喜剧', '爱情', '科幻', '悬疑', '犯罪', '恐怖', '奇幻', '动画',
    '纪录', '家庭', '历史', '战争', '武侠', '剧情', '古装', '冒险', '惊悚', '美食', '自然'
  ];

  function readStorage(key, fallback) {
    try {
      var raw = localStorage.getItem(key);
      return raw === null ? fallback : JSON.parse(raw);
    } catch (e) { return fallback; }
  }
  function saveStorage(key, value) {
    try { localStorage.setItem(key, JSON.stringify(value)); } catch (e) { /* ignore */ }
  }

  var state = {
    tab: 'filter-movie',
    configUrl: '',
    configId: 'demo',
    sources: [],
    items: [],
    hiddenSources: new Set(),
    featuredSources: new Set(),
    manualHidden: new Set(),
    userPinned: new Set(),
    customFeatured: new Set(),
    bound: new Set(),
    pendingAccount: new Set(),
    reasons: {},
    prefs: readStorage(STORAGE.prefs, {}),
    autoFilter: readStorage(STORAGE.autoFilter, true),
    autoFilterAccount: readStorage(STORAGE.autoFilterAccount, true),
    featuredLimit: 8,
    strict: readStorage(STORAGE.strict, true),
    genres: [],
    minRating: 0,
    query: '',
    showMore: false,
    showAccount: false,
    showBlocked: false,
    notice: ''
  };

  var $ = function (sel) { return document.querySelector(sel); };
  var esc = function (s) {
    return String(s == null ? '' : s).replace(/[&<>"']/g, function (c) {
      return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c];
    });
  };

  function persist() {
    saveStorage(STORAGE.strict, state.strict);
    saveStorage(STORAGE.configUrl, state.configUrl);
    saveStorage(STORAGE.autoFilter, state.autoFilter);
    saveStorage(STORAGE.autoFilterAccount, state.autoFilterAccount);
  }

  function persistPrefs() {
    var prev = state.prefs[state.configId] || {};
    state.prefs[state.configId] = Object.assign({}, prev, {
      hidden: Array.from(state.hiddenSources),
      featured: Array.from(state.featuredSources),
      manualHidden: Array.from(state.manualHidden),
      userPinned: Array.from(state.userPinned),
      customFeatured: Array.from(state.customFeatured),
      bound: Array.from(state.bound),
      autoFilterAccount: state.autoFilterAccount,
      featuredLimit: state.featuredLimit
    });
    saveStorage(STORAGE.prefs, state.prefs);
  }

  /** 自动规则 + 用户指定统一重算归类。 */
  function reclassify() {
    var r = F.classifySources(state.sources, {
      autoFilter: state.autoFilter,
      autoFilterAccount: state.autoFilterAccount,
      featuredLimit: state.featuredLimit,
      manualHidden: state.manualHidden,
      userPinned: state.userPinned,
      customKeywords: state.customFeatured,
      bound: state.bound
    });
    state.hiddenSources = r.hidden;
    state.featuredSources = r.featured;
    state.pendingAccount = r.pendingAccount;
    state.reasons = r.reasons;
    persistPrefs();
  }

  function setNotice(text, kind) {
    state.notice = text || '';
    var el = $('#notice');
    if (!text) { el.classList.add('hidden'); return; }
    el.textContent = text;
    el.classList.remove('hidden');
    el.style.color = kind === 'err' ? 'var(--danger)' : 'var(--accent)';
  }

  function status(text, kind) {
    var el = $('#config-status');
    el.textContent = text;
    el.className = 'config-status' + (kind ? ' ' + kind : '');
  }

  /* ---------- 数据源归类与记忆 ---------- */

  function activatePrefs(configId, sources) {
    state.configId = configId;
    var p = state.prefs[configId] || {};
    state.manualHidden = new Set(p.manualHidden || []);
    state.userPinned = new Set(p.userPinned || []);
    state.customFeatured = new Set(p.customFeatured || []);
    state.bound = new Set(p.bound || []);
    state.autoFilterAccount = p.autoFilterAccount !== undefined ? p.autoFilterAccount : true;
    state.featuredLimit = p.featuredLimit || 8;
    reclassify();
    state.showMore = false;
    state.showAccount = false;
    state.showBlocked = false;
  }

  function setSourceState(key, mode) {
    // mode: 'featured' | 'normal' | 'hidden' | 'bound'
    if (mode === 'featured') {
      state.userPinned.add(key);
      state.manualHidden.delete(key);
      state.bound.add(key);
    } else if (mode === 'hidden') {
      state.manualHidden.add(key);
      state.userPinned.delete(key);
    } else if (mode === 'bound') {
      if (state.bound.has(key)) state.bound.delete(key);
      else {
        state.bound.add(key);
        state.manualHidden.delete(key);
      }
    } else {
      state.manualHidden.delete(key);
      state.userPinned.delete(key);
      var s = state.sources.filter(function (x) { return x.key === key; })[0];
      if (s && F.isAccountRequiredSource(s)) state.bound.add(key);
    }
    reclassify();
    refreshSourceToggles();
  }

  function toggleHide(key) {
    if (state.hiddenSources.has(key)) {
      state.hiddenSources.delete(key);
      state.manualHidden.delete(key);
      var s = state.sources.filter(function (x) { return x.key === key; })[0];
      if (s && F.isAccountRequiredSource(s)) state.bound.add(key);
    } else {
      state.hiddenSources.add(key);
      state.featuredSources.delete(key);
      state.userPinned.delete(key);
      state.manualHidden.add(key);
    }
    reclassify();
    refreshSourceToggles();
  }

  function toggleFeatured(key) {
    if (state.userPinned.has(key) || F.matchesCustomKeyword(
        state.sources.filter(function (s) { return s.key === key; })[0], state.customFeatured)) {
      state.userPinned.delete(key);
      state.customFeatured.forEach(function (kw) {
        if (key.indexOf(kw) !== -1) state.customFeatured.delete(kw);
      });
    } else {
      state.userPinned.add(key);
      state.manualHidden.delete(key);
      state.bound.add(key);
    }
    reclassify();
    refreshSourceToggles();
  }

  function groups() {
    var featured = [], more = [], account = [], blocked = [];
    state.sources.forEach(function (s) {
      if (state.hiddenSources.has(s.key)) {
        if (state.pendingAccount.has(s.key)) account.push(s);
        else blocked.push(s);
      } else if (state.featuredSources.has(s.key)) featured.push(s);
      else more.push(s);
    });
    return { featured: featured, more: more, account: account, blocked: blocked };
  }

  /* ---------- 配置加载 ---------- */

  function buildSourcesFromConfig(config) {
    var sites = Array.isArray(config.sites) ? config.sites : [];
    var seen = new Set();
    var out = [];
    sites.forEach(function (site) {
      var key = String(site.key || site.name || '').trim();
      var name = String(site.name || site.key || '').trim();
      if (!key || seen.has(key)) return;
      seen.add(key);
      out.push({ key: key, name: name, api: String(site.api || '') });
    });
    return out;
  }

  function mapItemsToSources(items, sources) {
    if (!sources.length) return items;
    return items.map(function (item, idx) {
      var copy = Object.assign({}, item);
      copy.sourceKey = sources[idx % sources.length].key;
      return copy;
    });
  }

  function applyDemo(demo, config, configId) {
    if (config) {
      var cfgSources = buildSourcesFromConfig(config);
      if (cfgSources.length) {
        state.sources = cfgSources;
        state.items = Array.isArray(config.items)
          ? config.items
          : mapItemsToSources(demo.items || [], cfgSources);
        activatePrefs(configId || state.configUrl, cfgSources);
        var g = groups();
        setNotice(
          '已加载接口配置：共 ' + cfgSources.length + ' 个源，默认精选 ' + g.featured.length +
          ' 个、自动屏蔽无意义/非点播 ' + g.blocked.length + ' 个；其余 ' + g.more.length +
          ' 个可在「更多数据源」按需启用。当前使用演示片库演示筛选与定制逻辑。'
        );
      } else {
        state.sources = demo.sources || [];
        state.items = demo.items || [];
        activatePrefs(configId || 'demo', state.sources);
      }
    } else {
      state.sources = demo.sources || [];
      state.items = demo.items || [];
      activatePrefs('demo', state.sources);
      setNotice('');
    }
    render();
    if (!$('#settings-modal').classList.contains('hidden')) renderSettingsSources();
  }

  function fetchJson(url) {
    return fetch(url, { cache: 'no-store' }).then(function (resp) {
      if (!resp.ok) throw new Error('HTTP ' + resp.status);
      return resp.json();
    });
  }

  function loadDemoCatalog() {
    return fetchJson('data/demo-catalog.json').catch(function () {
      if (window.DEMO_CATALOG) return window.DEMO_CATALOG;
      throw new Error('无法读取演示片库');
    });
  }

  function loadConfigUrl(url, isPreset) {
    url = (url || '').trim();
    if (!url) { status('请输入接口配置地址', 'err'); return; }
    $('#config-url').value = url;
    status('加载中…');
    fetchJson(url).then(function (config) {
      if (!config || !Array.isArray(config.sites)) throw new Error('不是有效的 TVBox 配置（缺少 sites）');
      state.configUrl = url;
      persist();
      return loadDemoCatalog().then(function (demo) {
        applyDemo(demo, config, url);
        status('已加载 ' + config.sites.length + ' 个源', 'ok');
      });
    }).catch(function (err) {
      status('加载失败', 'err');
      setNotice(
        '配置地址加载失败：' + err.message +
        '。若为跨域限制，请确认目标开启 CORS，或用本地地址（如 ../fty.json）并通过 HTTP 服务打开本页。' +
        (isPreset ? ' 也可直接使用演示片库体验全部功能。' : ''),
        'err'
      );
    });
  }

  /* ---------- 视图渲染 ---------- */

  function renderTabs() {
    $('#tabs').innerHTML = TABS.map(function (t) {
      return '<button data-tab="' + t.id + '" class="' + (state.tab === t.id ? 'active' : '') + '">' +
        esc(t.label) + '</button>';
    }).join('');
  }

  function sourceName(key) {
    for (var i = 0; i < state.sources.length; i++) {
      if (state.sources[i].key === key) return state.sources[i].name;
    }
    return key || '';
  }

  function cardHtml(item) {
    var score = Number(item.rating) || 0;
    var scoreLabel = score > 0 ? '评分: ' + score.toFixed(1) : '评分: 0';
    var tone = item.tone || '#394254';
    return '<div class="card" title="' + esc(item.title) + '">' +
      '<div class="card-poster" style="background:linear-gradient(155deg,' + esc(tone) + ',#14171f)">' +
      esc(item.title) + '</div>' +
      '<div class="card-top">' +
        '<span class="source-tag">' + esc(sourceName(item.sourceKey)) + '</span>' +
        '<span class="ep-tag">' + esc(item.episode || (item.year || '')) + '</span>' +
      '</div>' +
      '<div class="card-bottom">' +
        '<span class="rating-badge' + (score > 0 ? '' : ' zero') + '">' + scoreLabel + '</span>' +
        '<div class="card-title">' + esc(item.title) + '</div>' +
        '<div class="card-sub">' + esc((item.genres || []).join(' / ')) + ' · ' + esc(item.year || '') + '</div>' +
      '</div>' +
    '</div>';
  }

  function gridHtml(items, emptyText) {
    if (!items.length) return '<div class="empty">' + esc(emptyText || '没有符合条件的影片') + '</div>';
    return '<div class="grid">' + items.map(cardHtml).join('') + '</div>';
  }

  function visibleItems() {
    return state.items.filter(function (it) {
      return F.isSourceVisible(it.sourceKey, state.hiddenSources);
    });
  }

  function renderFilterView(tab) {
    var genres = state.genres;
    var ratingOptions = [0, 6, 7, 8, 9];
    var result = F.filterItems(state.items, {
      mediaType: tab.mediaType,
      genres: genres,
      minRating: state.minRating,
      hiddenSources: state.hiddenSources
    });

    $('#content').innerHTML =
      '<div class="filter-bar">' +
        '<div class="filter-row"><div class="filter-label">类型（多选）</div><div class="chips" id="genre-chips">' +
          GENRES.map(function (g) {
            return '<button class="chip' + (genres.indexOf(g) !== -1 ? ' selected' : '') +
              '" data-genre="' + esc(g) + '">' + esc(g) + '</button>';
          }).join('') +
        '</div></div>' +
        '<div class="filter-row"><div class="filter-label">评分下限</div><div class="chips" id="rating-chips">' +
          ratingOptions.map(function (r) {
            return '<button class="chip rating' + (state.minRating === r ? ' selected' : '') +
              '" data-rating="' + r + '">' + (r === 0 ? '全部' : r + '+') + '</button>';
          }).join('') +
        '</div></div>' +
        '<div class="filter-meta">' +
          '<div class="filter-hint">多选类型取<strong>交集</strong>（同时满足全部已选类型）' +
            (genres.length ? '：' + esc(genres.join(' ∩ ')) : '，例如「科幻 + 悬疑」') +
            ' · 评分 6+/7+/8+/9+ 为累计下限（>6 / >7 / >8 / >9），不是区间</div>' +
          '<div style="display:flex;align-items:center;gap:12px">' +
            '<div class="result-count">共 <em>' + result.items.length + '</em> 部（全部 ' + result.total + '）</div>' +
            '<button class="btn-ghost btn-sm" id="reset-filters">重置筛选</button>' +
          '</div>' +
        '</div>' +
      '</div>' +
      '<div id="filter-results">' + gridHtml(result.items) + '</div>';

    $('#genre-chips').addEventListener('click', function (e) {
      var btn = e.target.closest('[data-genre]');
      if (!btn) return;
      var g = btn.getAttribute('data-genre');
      var idx = state.genres.indexOf(g);
      if (idx === -1) state.genres.push(g);
      else state.genres.splice(idx, 1);
      renderFilterView(tab);
    });
    $('#rating-chips').addEventListener('click', function (e) {
      var btn = e.target.closest('[data-rating]');
      if (!btn) return;
      state.minRating = Number(btn.getAttribute('data-rating'));
      renderFilterView(tab);
    });
    $('#reset-filters').addEventListener('click', function () {
      state.genres = [];
      state.minRating = 0;
      renderFilterView(tab);
    });
  }

  function sourceRowHtml(s, mode) {
    var pinned = state.userPinned.has(s.key) || F.matchesCustomKeyword(s, state.customFeatured);
    var starred = state.featuredSources.has(s.key);
    var reason = state.reasons[s.key] || '';
    var bindBtn = mode === 'account'
      ? '<button class="src-btn bind' + (state.bound.has(s.key) ? ' on' : '') + '" data-act="bound" data-key="' +
        esc(s.key) + '" title="标记已绑定账号">' + (state.bound.has(s.key) ? '已绑' : '绑定') + '</button>'
      : '';
    var buttons =
      '<button class="src-btn star' + (pinned ? ' on' : '') + '" data-act="featured" data-key="' + esc(s.key) +
      '" title="设为常用精选（' + (pinned ? '用户指定' : (starred ? '自动推荐' : '未精选')) + '）">' +
      (pinned ? '★' : (starred ? '☆' : '·')) + '</button>' +
      bindBtn +
      '<button class="src-btn eye" data-act="hide" data-key="' + esc(s.key) +
      '" title="显示/屏蔽该源">' + (mode === 'blocked' || mode === 'account' ? '恢复' :
        (state.hiddenSources.has(s.key) ? '🙈' : '👁')) + '</button>';
    return '<div class="source-item' + (mode === 'blocked' || mode === 'account' ? ' off' : '') + '">' +
      '<span class="source-name" title="' + esc(s.name) + '">' + esc(s.name) +
      (reason ? '<span class="src-reason"> · ' + esc(reason) + '</span>' : '') + '</span>' + buttons +
    '</div>';
  }

  function renderSearchSidebar() {
    var g = groups();
    var html =
      '<div class="sidebar-title">数据源 · 精选定制</div>' +
      '<div class="sidebar-actions">' +
        '<button id="sources-featured-only" class="btn-ghost btn-sm">仅显示精选</button>' +
        '<button id="sources-show-all" class="btn-ghost btn-sm">全部显示</button>' +
      '</div>' +
      '<div class="sidebar-group-label">常用精选 (' + g.featured.length + ')</div>' +
      (g.featured.length ? g.featured.map(function (s) { return sourceRowHtml(s, 'featured'); }).join('')
        : '<div class="sidebar-empty">暂无精选源，可在下方 ☆ 设置</div>') +
      '<button class="sidebar-toggle" id="toggle-more">' +
        (state.showMore ? '▾' : '▸') + ' 更多数据源 (' + g.more.length + ')</button>';
    if (state.showMore) {
      html += g.more.length
        ? g.more.map(function (s) { return sourceRowHtml(s, 'more'); }).join('')
        : '<div class="sidebar-empty">没有更多源</div>';
    }
    html += '<button class="sidebar-toggle" id="toggle-account">' +
      (state.showAccount ? '▾' : '▸') + ' 需绑定/可能失效 (' + g.account.length + ')</button>';
    if (state.showAccount) {
      html += g.account.length
        ? g.account.map(function (s) { return sourceRowHtml(s, 'account'); }).join('')
        : '<div class="sidebar-empty">没有需绑定的源</div>';
    }
    html += '<button class="sidebar-toggle" id="toggle-blocked">' +
      (state.showBlocked ? '▾' : '▸') + ' 已屏蔽/失效 (' + g.blocked.length + ')</button>';
    if (state.showBlocked) {
      html += g.blocked.length
        ? g.blocked.map(function (s) { return sourceRowHtml(s, 'blocked'); }).join('')
        : '<div class="sidebar-empty">没有被屏蔽的源</div>';
    }
    return html;
  }

  function renderSearchResults() {
    var result = F.filterItems(state.items, {
      query: state.query,
      strict: state.strict,
      hiddenSources: state.hiddenSources
    });
    $('#search-count').textContent = '搜索 (' + result.items.length + '/' + result.total + ')';
    $('#search-results').innerHTML = gridHtml(
      result.items,
      state.query ? '严格模式下没有匹配的影片，可尝试关闭严格模式或调整关键词' : '请输入片名开始搜索'
    );
  }

  function renderSearchView() {
    $('#content').innerHTML =
      '<div class="search-layout">' +
        '<aside class="source-sidebar" id="source-sidebar">' + renderSearchSidebar() + '</aside>' +
        '<section class="search-panel">' +
          '<div class="search-bar">' +
            '<input type="text" id="search-input" placeholder="输入片名，严格匹配完全一致或严格子集…" value="' + esc(state.query) + '" />' +
            '<label class="strict-pill' + (state.strict ? ' on' : '') + '" id="strict-pill">' +
              '<input type="checkbox" id="strict-checkbox"' + (state.strict ? ' checked' : '') + ' /> 片名严格模式' +
            '</label>' +
            '<div class="strict-tip">严格模式：仅显示「片名与关键词完全一致」或「片名是关键词严格子集」的影片；' +
              '例如搜「梦响年代 全22集」命中「梦响年代」，不会显示「梦响年代：番外篇」「梦响年代解说」。</div>' +
          '</div>' +
          '<div class="result-count" id="search-count" style="margin-bottom:12px"></div>' +
          '<div id="search-results"></div>' +
        '</section>' +
      '</div>';

    $('#source-sidebar').addEventListener('click', function (e) {
      if (e.target.closest('#sources-show-all')) {
        state.manualHidden = new Set();
        state.autoFilter = false;
        state.autoFilterAccount = false;
        persist();
        reclassify();
        refreshSourceToggles();
        return;
      }
      if (e.target.closest('#sources-featured-only')) {
        state.manualHidden = new Set();
        state.userPinned = new Set();
        state.customFeatured = new Set();
        state.bound = new Set();
        state.autoFilter = true;
        state.autoFilterAccount = true;
        state.featuredLimit = 8;
        persist();
        reclassify();
        refreshSourceToggles();
        return;
      }
      if (e.target.closest('#toggle-more')) { state.showMore = !state.showMore; refreshSourceToggles(); return; }
      if (e.target.closest('#toggle-account')) { state.showAccount = !state.showAccount; refreshSourceToggles(); return; }
      if (e.target.closest('#toggle-blocked')) { state.showBlocked = !state.showBlocked; refreshSourceToggles(); return; }
      var btn = e.target.closest('[data-act]');
      if (!btn) return;
      var key = btn.getAttribute('data-key');
      var act = btn.getAttribute('data-act');
      if (act === 'featured') toggleFeatured(key);
      else if (act === 'bound') setSourceState(key, 'bound');
      else toggleHide(key);
    });

    $('#search-input').addEventListener('input', function (e) {
      state.query = e.target.value;
      renderSearchResults();
    });
    $('#strict-checkbox').addEventListener('change', function (e) {
      state.strict = e.target.checked;
      $('#strict-pill').classList.toggle('on', state.strict);
      $('#strict-toggle').checked = state.strict;
      persist();
      renderSearchResults();
    });
    renderSearchResults();
  }

  function refreshSourceToggles() {
    var sidebar = $('#source-sidebar');
    if (sidebar) sidebar.innerHTML = renderSearchSidebar();
    if (!$('#settings-modal').classList.contains('hidden')) renderSettingsSources();
    if (state.tab === 'search') renderSearchResults();
    else render();
  }

  function renderHomeView(tab) {
    var list = visibleItems();
    if (tab.kind === 'hot-movie') list = list.filter(function (i) { return i.mediaType === 'movie'; });
    if (tab.kind === 'hot-tv') list = list.filter(function (i) { return i.mediaType === 'tv'; });
    if (tab.kind === 'rank') {
      list = list.filter(function (i) { return i.mediaType === tab.mediaType; })
        .sort(function (a, b) { return (Number(b.rating) || 0) - (Number(a.rating) || 0); });
    }
    var title = TABS.filter(function (t) { return t.id === state.tab; })[0].label;
    $('#content').innerHTML =
      '<div class="filter-meta" style="margin-bottom:14px"><div class="result-count">' + esc(title) +
      ' · <em>' + list.length + '</em> 部</div><div class="filter-hint">常用源 ' +
      state.featuredSources.size + ' 个 · 已屏蔽 ' + state.hiddenSources.size +
      ' 个，可在「搜索」左栏或「设置」中定制</div></div>' +
      gridHtml(list);
  }

  function render() {
    renderTabs();
    var tab = TABS.filter(function (t) { return t.id === state.tab; })[0] || TABS[0];
    if (tab.kind === 'filter') renderFilterView(tab);
    else if (tab.kind === 'search') renderSearchView();
    else renderHomeView(tab);
  }

  /* ---------- 设置弹窗 ---------- */

  function renderSettingsSources() {
    var kw = ($('#source-filter-input').value || '').trim().toLowerCase();
    var g = groups();
    var sections = [
      { title: '常用精选（★用户指定 / ☆自动推荐）', list: g.featured },
      { title: '其他可用（折叠在「更多数据源」）', list: g.more },
      { title: '需绑定 / 可能失效（网盘、磁力等）', list: g.account },
      { title: '已屏蔽 / 失效（不显示）', list: g.blocked }
    ];
    $('#settings-sources').innerHTML = sections.map(function (sec) {
      var list = sec.list.filter(function (s) {
        return !kw || s.name.toLowerCase().indexOf(kw) !== -1 || s.key.toLowerCase().indexOf(kw) !== -1;
      });
      return '<div class="settings-group"><div class="settings-group-title">' + esc(sec.title) +
        ' (' + list.length + ')</div>' + (list.length
          ? list.map(function (s) {
              var mode = state.hiddenSources.has(s.key) ? 'hidden'
                : (state.featuredSources.has(s.key) ? 'featured' : 'normal');
              var diag = F.diagnoseSource(s);
              var tag = diag.accountRequired
                ? (state.bound.has(s.key) ? '[已绑定]' : '[需绑定]')
                : (diag.lowValue ? '[非点播]' : '');
              var prefix = mode === 'featured'
                ? ((state.userPinned.has(s.key) || F.matchesCustomKeyword(s, state.customFeatured)) ? '★ ' : '☆ ')
                : (mode === 'hidden' ? '✕ ' : '· ');
              return '<div class="settings-source-row" title="' + esc(s.name) + '">' +
                '<span class="settings-source-name">' + prefix + esc(s.name) + ' ' + tag + '</span>' +
                '<div class="state-btns">' +
                  '<button data-mode="featured" data-key="' + esc(s.key) + '" class="' + (mode === 'featured' ? 'active' : '') + '">常用</button>' +
                  '<button data-mode="normal" data-key="' + esc(s.key) + '" class="' + (mode === 'normal' ? 'active' : '') + '">显示</button>' +
                  '<button data-mode="hidden" data-key="' + esc(s.key) + '" class="' + (mode === 'hidden' ? 'active' : '') + '">屏蔽</button>' +
                  '<button data-mode="bound" data-key="' + esc(s.key) + '" class="' + (state.bound.has(s.key) ? 'active' : '') + '">已绑定</button>' +
                '</div>' +
              '</div>';
            }).join('')
          : '<div class="hint">无</div>') + '</div>';
    }).join('');
  }

  function openSettings() {
    $('#strict-toggle').checked = state.strict;
    $('#auto-filter-toggle').checked = state.autoFilter;
    $('#auto-account-toggle').checked = state.autoFilterAccount;
    $('#custom-featured-input').value = Array.from(state.customFeatured).join(', ');
    $('#featured-limit-btn').textContent = '精选数量：' + state.featuredLimit;
    $('#source-filter-input').value = '';
    renderSettingsSources();
    $('#settings-modal').classList.remove('hidden');
  }
  function closeSettings() { $('#settings-modal').classList.add('hidden'); }

  /* ---------- 初始化 ---------- */

  function bindGlobalEvents() {
    $('#tabs').addEventListener('click', function (e) {
      var btn = e.target.closest('[data-tab]');
      if (!btn) return;
      state.tab = btn.getAttribute('data-tab');
      render();
    });
    $('#config-form').addEventListener('submit', function (e) {
      e.preventDefault();
      loadConfigUrl($('#config-url').value, false);
    });
    $('#preset-fty').addEventListener('click', function () {
      loadConfigUrl('../fty.json', true);
    });
    $('#preset-demo').addEventListener('click', function () {
      loadDemoCatalog().then(function (demo) {
        state.configUrl = '';
        $('#config-url').value = '';
        persist();
        applyDemo(demo, null, 'demo');
        status('演示片库已加载', 'ok');
      });
    });
    $('#open-settings').addEventListener('click', openSettings);
    $('#close-settings').addEventListener('click', closeSettings);
    $('#done-settings').addEventListener('click', closeSettings);
    $('#modal-backdrop').addEventListener('click', closeSettings);
    $('#strict-toggle').addEventListener('change', function (e) {
      state.strict = e.target.checked;
      persist();
      var pill = $('#strict-pill');
      if (pill) {
        pill.classList.toggle('on', state.strict);
        var cb = $('#strict-checkbox');
        if (cb) cb.checked = state.strict;
      }
      if (state.tab === 'search') renderSearchResults();
    });
    $('#auto-filter-toggle').addEventListener('change', function (e) {
      state.autoFilter = e.target.checked;
      persist();
      reclassify();
      renderSettingsSources();
      refreshSourceToggles();
    });
    $('#auto-account-toggle').addEventListener('change', function (e) {
      state.autoFilterAccount = e.target.checked;
      persist();
      reclassify();
      renderSettingsSources();
      refreshSourceToggles();
    });
    $('#save-custom-featured').addEventListener('click', function () {
      state.customFeatured = new Set(
        ($('#custom-featured-input').value || '').split(/[,，;；\s\n]+/).filter(Boolean)
      );
      reclassify();
      renderSettingsSources();
      refreshSourceToggles();
    });
    $('#featured-limit-btn').addEventListener('click', function () {
      state.featuredLimit = state.featuredLimit >= 12 ? 4 : state.featuredLimit + 2;
      $('#featured-limit-btn').textContent = '精选数量：' + state.featuredLimit;
      reclassify();
      renderSettingsSources();
      refreshSourceToggles();
    });
    $('#reset-auto-sources').addEventListener('click', function () {
      state.manualHidden = new Set();
      state.userPinned = new Set();
      state.customFeatured = new Set();
      state.bound = new Set();
      state.autoFilter = true;
      state.autoFilterAccount = true;
      state.featuredLimit = 8;
      $('#auto-filter-toggle').checked = true;
      $('#auto-account-toggle').checked = true;
      $('#custom-featured-input').value = '';
      $('#featured-limit-btn').textContent = '精选数量：8';
      persist();
      reclassify();
      renderSettingsSources();
      refreshSourceToggles();
    });
    $('#source-filter-input').addEventListener('input', renderSettingsSources);
    $('#settings-sources').addEventListener('click', function (e) {
      var btn = e.target.closest('button[data-mode]');
      if (!btn) return;
      setSourceState(btn.getAttribute('data-key'), btn.getAttribute('data-mode'));
    });
    $('#sources-all').addEventListener('click', function () {
      state.hiddenSources = new Set();
      persistPrefs();
      renderSettingsSources();
      refreshSourceToggles();
    });
    $('#sources-none').addEventListener('click', function () {
      state.hiddenSources = new Set(state.sources.map(function (s) { return s.key; }));
      persistPrefs();
      renderSettingsSources();
      refreshSourceToggles();
    });
  }

  function init() {
    bindGlobalEvents();
    state.configUrl = readStorage(STORAGE.configUrl, '');
    if (state.configUrl) $('#config-url').value = state.configUrl;
    loadDemoCatalog().then(function (demo) {
      applyDemo(demo, null, 'demo');
      if (state.configUrl) loadConfigUrl(state.configUrl, false);
    }).catch(function (err) {
      setNotice('演示片库加载失败：' + err.message, 'err');
    });
  }

  document.addEventListener('DOMContentLoaded', init);
})();
