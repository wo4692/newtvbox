/* global module, exports, define */
(function (root, factory) {
  if (typeof module === 'object' && module.exports) {
    module.exports = factory();
  } else {
    root.TVBoxFilter = factory();
  }
})(typeof self !== 'undefined' ? self : this, function () {
  'use strict';

  /**
   * 片名归一化：用于严格搜索。去除标点、空白、大小写差异与常见集数/画质后缀。
   */
  function normalizeTitle(input) {
    return String(input || '')
      .normalize('NFKC')
      .toLowerCase()
      .replace(/[·•・:：\-—_~～!！?？,，.。'"“”‘’()（）\[\]【】|｜/\\]/g, '')
      .replace(/\s+/g, '')
      .replace(/(更新至第?\d+集|第?\d+集全|全\d+集|\d+集全|完结|\d{4}年?|4k|1080p|720p|蓝光|超清|高清|国语|粤语|中字|hd|tc)$/g, '');
  }

  /**
   * 严格片名匹配：
   *   1) 归一化后片名与关键词完全一致；
   *   2) 或片名是关键词的严格子集（如搜「梦响年代 全22集」命中「梦响年代」）。
   * 不会命中「梦响年代番外篇」「梦响年代解说」这类含额外字样的无关影片。
   */
  var DERIVATIVE_WORDS = ['解说', '预告', '花絮', '混剪', '速看', '盘点', '精彩片段', '番外'];

  function hasDerivativeWord(s) {
    if (!s) return false;
    return DERIVATIVE_WORDS.some(function (w) { return s.indexOf(w) !== -1; });
  }

  /**
   * 关键词匹配：片名包含关键词即命中（如「哈利」命中「哈利·波特与魔法石」、
   * 「庆余年」命中「庆余年第二季」）；仅排除解说/预告/花絮/番外等衍生内容，
   * 除非关键词本身就包含这些词。
   */
  function strictTitleMatch(query, title) {
    var q = normalizeTitle(query);
    var t = normalizeTitle(title);
    if (!q || !t) return false;
    if (t.indexOf(q) === -1) return false;
    if (q !== t && hasDerivativeWord(t) && !hasDerivativeWord(q)) return false;
    return true;
  }

  /** 模糊匹配（关闭严格模式时的对照实现）：只要片名包含关键词即命中，不过滤衍生内容。 */
  function looseTitleMatch(query, title) {
    var q = normalizeTitle(query);
    var t = normalizeTitle(title);
    return Boolean(q && t && t.indexOf(q) !== -1);
  }

  function matchTitle(query, title, strict) {
    if (!query || !String(query).trim()) return true;
    return strict === false ? looseTitleMatch(query, title) : strictTitleMatch(query, title);
  }

  /**
   * 类型多选取交集：所选的每个 genre 都必须出现在影片类型中。
   * 例：选「科幻 + 悬疑」只保留同时属于科幻与悬疑的影片。
   */
  function matchGenres(itemGenres, selectedGenres) {
    if (!selectedGenres || !selectedGenres.length) return true;
    var set = new Set(Array.isArray(itemGenres) ? itemGenres : []);
    return selectedGenres.every(function (g) { return set.has(g); });
  }

  /** 评分下限（累计）：6+ / 7+ / 8+ / 9+ 表示评分大于该值（6+ 含 6.1~10，不是 6~7 区间）；无评分或 0 分在设定下限后不显示。 */
  function matchRating(rating, minRating) {
    var floor = Number(minRating) || 0;
    if (floor <= 0) return true;
    var score = Number(rating);
    return Number.isFinite(score) && score > floor;
  }

  function isSourceVisible(sourceKey, hiddenSources) {
    return !(hiddenSources && hiddenSources.has(sourceKey));
  }

  /**
   * 统一筛选入口。返回 { items, total, counts }。
   * options: { query, strict, genres, minRating, mediaType, hiddenSources }
   */
  function filterItems(items, options) {
    var opts = options || {};
    var hidden = opts.hiddenSources instanceof Set
      ? opts.hiddenSources
      : new Set(opts.hiddenSources || []);
    var genres = opts.genres || [];
    var minRating = Number(opts.minRating) || 0;
    var mediaType = opts.mediaType || '';
    var query = (opts.query || '').trim();
    var strict = opts.strict !== false;

    var kept = (items || []).filter(function (item) {
      if (!isSourceVisible(item.sourceKey, hidden)) return false;
      if (mediaType && item.mediaType !== mediaType) return false;
      if (!matchGenres(item.genres, genres)) return false;
      if (!matchRating(item.rating, minRating)) return false;
      if (!matchTitle(query, item.title, strict)) return false;
      return true;
    });

    var counts = { total: (items || []).length, visible: kept.length, hiddenBySource: 0 };
    counts.hiddenBySource = (items || []).filter(function (item) {
      return !isSourceVisible(item.sourceKey, hidden);
    }).length;
    return { items: kept, total: counts.total, counts: counts };
  }

  /** 复制一份隐藏数据源集合并切换某个源的显示状态（不可变更新）。 */
  function toggleSource(hiddenSources, sourceKey) {
    var next = new Set(hiddenSources || []);
    if (next.has(sourceKey)) next.delete(sourceKey);
    else next.add(sourceKey);
    return next;
  }

  /**
   * 数据源归类：把「配置/云盘/直播/音乐/短视/教育/网盘搜索/广告」等非点播或无意义源
   * 从默认左栏中剔除，只保留常用点播源，其余按需展开。
   */
  var LOW_VALUE_HINTS = [
    '配置', '推送', '广告', '请勿信', '直播', '看球', '音乐', '短视', '短剧',
    '小说', '有声', '课堂', '教育', '启蒙', '小学', '初中', '高中', '少儿', '儿童',
    '急救', '教学', '片单', '切源', '预告', '测试', '搜搜', '演唱会', 'MV', '本地'
  ];
  var ACCOUNT_HINTS = [
    '网盘', '云盘', '云播', '盘搜', '盘她', '盘他', '四盘', '磁力', '种子',
    '授权', '登录', '绑定', '夸克', '百度', '阿里', '天翼', '迅雷', '115',
    'PikPak', 'WebDAV', 'alist', '我的云盘'
  ];
  var ACCOUNT_API_HINTS = [
    'pan', 'seed', 'drive', 'xunlei', 'quark', 'baidu', 'tianyi', 'guangya',
    'webdav', 'alist', 'auth', 'login', 'mydrive'
  ];
  var FEATURED_HINTS = [
    '多多', '农民', '八零', '金牌', '师兄', '独播', '爱看', '半日', '看剧', '咕噜',
    '光影', '厂长', '立播', '瓜子', '花生', '糯米', '文采', '奶酪', '荐片', '热播',
    '风云', '皮蛋', '剧迷', '聚剧', '粤迷', '韩迷', '玩偶', '不卡', '秒播', '多线'
  ];

  function isLowValueSource(source) {
    var text = String((source && source.name) || '') + ' ' + String((source && source.key) || '');
    var lower = text.toLowerCase();
    return LOW_VALUE_HINTS.some(function (hint) {
      return lower.indexOf(hint.toLowerCase()) !== -1;
    });
  }

  function isAccountRequiredSource(source) {
    if (!source) return false;
    var text = (String(source.name || '') + ' ' + String(source.key || '')).toLowerCase();
    if (ACCOUNT_HINTS.some(function (hint) { return text.indexOf(hint.toLowerCase()) !== -1; })) return true;
    var api = String(source.api || '').toLowerCase();
    return ACCOUNT_API_HINTS.some(function (hint) { return api.indexOf(hint) !== -1; });
  }

  /** 诊断源可用性：区分「非点播/无意义」与「需绑定网盘/账号，可能失效」。 */
  function diagnoseSource(source) {
    var accountRequired = isAccountRequiredSource(source);
    var lowValue = !accountRequired && isLowValueSource(source);
    return {
      accountRequired: accountRequired,
      lowValue: lowValue,
      reason: accountRequired ? '需绑定网盘/账号' : (lowValue ? '非点播/无意义' : '可用')
    };
  }

  function matchesCustomKeyword(source, keywords) {
    if (!source || !keywords || !keywords.size) return false;
    var text = (String(source.name || '') + ' ' + String(source.key || '')).toLowerCase();
    var hit = false;
    keywords.forEach(function (kw) {
      var k = String(kw || '').trim().toLowerCase();
      if (k && text.indexOf(k) !== -1) hit = true;
    });
    return hit;
  }

  function isFeaturedCandidate(source) {
    if (isLowValueSource(source) || isAccountRequiredSource(source)) return false;
    var text = String((source && source.name) || '') + ' ' + String((source && source.key) || '');
    return FEATURED_HINTS.some(function (hint) { return text.indexOf(hint) !== -1; });
  }

  /** 已知常用好用的源 key（优先于名称启发式，按配置顺序取前 N 个） */
  var FEATURED_KEYS = [
    '咕噜', '多多', '师兄', '半日99', '看剧', '独播影视', '金牌影视', '爱看机器人',
    '光影', '厂长', '立播', '瓜子', '糯米', '奶酪', '荐片', '玩偶', '剧迷', '花生'
  ];

  /**
   * 自动 + 用户指定混合归类：
   * 返回 { hidden, featured, pendingAccount, pinned, reasons }。
   * 用户手动屏蔽最高优先；用户指定精选（userPinned / customKeywords）覆盖自动规则；
   * 随后自动识别需绑定账号与非点播源，最后用自动推荐补足精选名额。
   */
  function classifySources(sources, options) {
    var opts = options || {};
    var limit = opts.featuredLimit || 8;
    var autoFilter = opts.autoFilter !== false;
    var autoFilterAccount = opts.autoFilterAccount !== false;
    var manualHidden = opts.manualHidden || new Set();
    var userPinned = opts.userPinned || new Set();
    var customKeywords = opts.customKeywords || new Set();
    var bound = opts.bound || new Set();
    var hidden = new Set();
    var featured = new Set();
    var pendingAccount = new Set();
    var pinned = new Set();
    var reasons = {};
    var list = sources || [];

    list.forEach(function (s) {
      if (manualHidden.has(s.key)) {
        hidden.add(s.key);
        reasons[s.key] = '手动屏蔽';
        return;
      }
      if (userPinned.has(s.key) || matchesCustomKeyword(s, customKeywords)) {
        featured.add(s.key);
        pinned.add(s.key);
        return;
      }
      var d = diagnoseSource(s);
      if (d.accountRequired && autoFilterAccount && !bound.has(s.key)) {
        hidden.add(s.key);
        pendingAccount.add(s.key);
        reasons[s.key] = d.reason;
        return;
      }
      if (d.lowValue && autoFilter) {
        hidden.add(s.key);
        reasons[s.key] = d.reason;
      }
    });
    // 自动推荐精选：用户指定优先全量保留，自动推荐仅在剩余名额内补齐
    list.forEach(function (s) {
      if (featured.size >= limit) return;
      if (!hidden.has(s.key) && !featured.has(s.key) && FEATURED_KEYS.indexOf(s.key) !== -1) featured.add(s.key);
    });
    list.forEach(function (s) {
      if (featured.size >= limit) return;
      if (!hidden.has(s.key) && !featured.has(s.key) && isFeaturedCandidate(s)) featured.add(s.key);
    });
    return {
      hidden: hidden, featured: featured, pendingAccount: pendingAccount,
      pinned: pinned, reasons: reasons
    };
  }

  return {
    normalizeTitle: normalizeTitle,
    strictTitleMatch: strictTitleMatch,
    looseTitleMatch: looseTitleMatch,
    matchTitle: matchTitle,
    matchGenres: matchGenres,
    matchRating: matchRating,
    isSourceVisible: isSourceVisible,
    filterItems: filterItems,
    toggleSource: toggleSource,
    isLowValueSource: isLowValueSource,
    isAccountRequiredSource: isAccountRequiredSource,
    diagnoseSource: diagnoseSource,
    matchesCustomKeyword: matchesCustomKeyword,
    isFeaturedCandidate: isFeaturedCandidate,
    classifySources: classifySources,
    RATING_OPTIONS: [0, 6, 7, 8, 9]
  };
});
