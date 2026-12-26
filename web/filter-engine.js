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
  function strictTitleMatch(query, title) {
    var q = normalizeTitle(query);
    var t = normalizeTitle(title);
    if (!q || !t) return false;
    return q === t || (t.length < q.length && q.indexOf(t) !== -1);
  }

  /** 模糊匹配（对照用）：关键词只要是片名的子串即命中。 */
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

  /** 评分区间筛选：6+ / 7+ / 8+ / 9+，无评分或 0 分在设定下限后不显示。 */
  function matchRating(rating, minRating) {
    var floor = Number(minRating) || 0;
    if (floor <= 0) return true;
    var score = Number(rating);
    return Number.isFinite(score) && score >= floor;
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
    RATING_OPTIONS: [0, 6, 7, 8, 9]
  };
});
