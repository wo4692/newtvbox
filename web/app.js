/* global TVBoxFilter */
(function () {
  'use strict';

  var F = window.TVBoxFilter;
  var STORAGE = {
    hidden: 'ntb.hiddenSources',
    strict: 'ntb.strict',
    configUrl: 'ntb.configUrl'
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
    sources: [],
    items: [],
    hiddenSources: new Set(readStorage(STORAGE.hidden, [])),
    strict: readStorage(STORAGE.strict, true),
    genres: [],
    minRating: 0,
    query: '',
    notice: ''
  };

  var $ = function (sel) { return document.querySelector(sel); };
  var esc = function (s) {
    return String(s == null ? '' : s).replace(/[&<>"']/g, function (c) {
      return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c];
    });
  };

  function persist() {
    saveStorage(STORAGE.hidden, Array.from(state.hiddenSources));
    saveStorage(STORAGE.strict, state.strict);
    saveStorage(STORAGE.configUrl, state.configUrl);
  }

  function setNotice(text, kind) {
    state.notice = text || '';
    var el = $('#notice');
    if (!text) { el.classList.add('hidden'); return; }
    el.textContent = text;
    el.classList.remove('hidden');
    if (kind === 'err') el.style.color = 'var(--danger)';
    else el.style.color = 'var(--accent)';
  }

  function status(text, kind) {
    var el = $('#config-status');
    el.textContent = text;
    el.className = 'config-status' + (kind ? ' ' + kind : '');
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

  function applyDemo(demo, config) {
    if (config) {
      var cfgSources = buildSourcesFromConfig(config);
      if (cfgSources.length) {
        state.sources = cfgSources;
        state.items = Array.isArray(config.items)
          ? config.items
          : mapItemsToSources(demo.items || [], cfgSources);
        setNotice(
          '已加载接口配置：' + cfgSources.length + ' 个数据源。' +
          '当前使用演示片库演示筛选/定制/严格搜索；饭太硬 csp_* 等私有源需安卓客户端 spider 运行时，网页端不直接请求其播放接口。'
        );
      } else {
        state.sources = demo.sources || [];
        state.items = demo.items || [];
      }
    } else {
      state.sources = demo.sources || [];
      state.items = demo.items || [];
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
        applyDemo(demo, config);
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

  function sourceName(key) {
    for (var i = 0; i < state.sources.length; i++) {
      if (state.sources[i].key === key) return state.sources[i].name;
    }
    return key || '';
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

    var html =
      '<div class="filter-bar">' +
        '<div class="filter-row"><div class="filter-label">类型（多选）</div><div class="chips" id="genre-chips">' +
          GENRES.map(function (g) {
            return '<button class="chip' + (genres.indexOf(g) !== -1 ? ' selected' : '') +
              '" data-genre="' + esc(g) + '">' + esc(g) + '</button>';
          }).join('') +
        '</div></div>' +
        '<div class="filter-row"><div class="filter-label">评分区间</div><div class="chips" id="rating-chips">' +
          ratingOptions.map(function (r) {
            return '<button class="chip rating' + (state.minRating === r ? ' selected' : '') +
              '" data-rating="' + r + '">' + (r === 0 ? '全部' : r + '+') + '</button>';
          }).join('') +
        '</div></div>' +
        '<div class="filter-meta">' +
          '<div class="filter-hint">多选类型取<strong>交集</strong>（同时满足全部已选类型）' +
            (genres.length ? '：' + esc(genres.join(' ∩ ')) : '，例如「科幻 + 悬疑」') +
            ' · 评分 6+/7+/8+/9+ 为下限筛选</div>' +
          '<div style="display:flex;align-items:center;gap:12px">' +
            '<div class="result-count">共 <em>' + result.items.length + '</em> 部（全部 ' + result.total + '）</div>' +
            '<button class="btn-ghost btn-sm" id="reset-filters">重置筛选</button>' +
          '</div>' +
        '</div>' +
      '</div>' +
      '<div id="filter-results">' + gridHtml(result.items) + '</div>';

    $('#content').innerHTML = html;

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

  function renderSearchSidebar() {
    var html = '<h3>数据源 · 显示定制</h3>' +
      '<button class="source-item all" id="sources-show-all">全部显示</button>' +
      state.sources.map(function (s) {
        var off = state.hiddenSources.has(s.key);
        return '<button class="source-item' + (off ? ' off' : '') + '" data-source="' + esc(s.key) + '">' +
          '<span class="source-name">' + esc(s.name) + '</span>' +
          '<span class="eye">' + (off ? '🙈' : '👁') + '</span>' +
        '</button>';
      }).join('');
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
        state.hiddenSources = new Set();
        persist();
        refreshSourceToggles();
        return;
      }
      var btn = e.target.closest('[data-source]');
      if (!btn) return;
      state.hiddenSources = F.toggleSource(state.hiddenSources, btn.getAttribute('data-source'));
      persist();
      refreshSourceToggles();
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
      ' · <em>' + list.length + '</em> 部</div><div class="filter-hint">已隐藏 ' +
      state.hiddenSources.size + ' 个数据源，可在「搜索」左栏或「设置」中定制</div></div>' +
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
    var list = state.sources.filter(function (s) {
      return !kw || s.name.toLowerCase().indexOf(kw) !== -1 || s.key.toLowerCase().indexOf(kw) !== -1;
    });
    $('#settings-sources').innerHTML = list.map(function (s) {
      var checked = !state.hiddenSources.has(s.key);
      return '<label class="settings-source">' +
        '<input type="checkbox" data-source="' + esc(s.key) + '"' + (checked ? ' checked' : '') + ' />' +
        '<span title="' + esc(s.name) + '">' + esc(s.name) + '</span>' +
      '</label>';
    }).join('') || '<div class="hint">没有匹配的数据源</div>';
  }

  function openSettings() {
    $('#strict-toggle').checked = state.strict;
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
        applyDemo(demo, null);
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
    $('#source-filter-input').addEventListener('input', renderSettingsSources);
    $('#sources-all').addEventListener('click', function () {
      state.hiddenSources = new Set();
      persist();
      renderSettingsSources();
      refreshSourceToggles();
    });
    $('#sources-none').addEventListener('click', function () {
      state.hiddenSources = new Set(state.sources.map(function (s) { return s.key; }));
      persist();
      renderSettingsSources();
      refreshSourceToggles();
    });
    $('#settings-sources').addEventListener('change', function (e) {
      var cb = e.target.closest('input[data-source]');
      if (!cb) return;
      var key = cb.getAttribute('data-source');
      if (cb.checked) state.hiddenSources.delete(key);
      else state.hiddenSources.add(key);
      persist();
      refreshSourceToggles();
    });
  }

  function init() {
    bindGlobalEvents();
    state.configUrl = readStorage(STORAGE.configUrl, '');
    if (state.configUrl) $('#config-url').value = state.configUrl;
    loadDemoCatalog().then(function (demo) {
      applyDemo(demo, null);
      if (state.configUrl) loadConfigUrl(state.configUrl, false);
    }).catch(function (err) {
      setNotice('演示片库加载失败：' + err.message, 'err');
    });
  }

  document.addEventListener('DOMContentLoaded', init);
})();
