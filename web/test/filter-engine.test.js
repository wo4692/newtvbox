const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const F = require('../filter-engine.js');

const items = [
  { id: '1', title: '梦响年代', mediaType: 'movie', genres: ['剧情', '爱情'], rating: 9.0, sourceKey: 'A' },
  { id: '2', title: '梦响年代：番外篇', mediaType: 'movie', genres: ['剧情'], rating: 6.2, sourceKey: 'A' },
  { id: '3', title: '梦响年代解说', mediaType: 'movie', genres: ['纪录'], rating: 5.5, sourceKey: 'B' },
  { id: '4', title: '盗梦空间', mediaType: 'movie', genres: ['科幻', '悬疑', '动作'], rating: 9.4, sourceKey: 'B' },
  { id: '5', title: '星际穿越', mediaType: 'movie', genres: ['科幻', '剧情'], rating: 9.3, sourceKey: 'C' },
  { id: '6', title: '明日乐园', mediaType: 'tv', genres: ['悬疑', '剧情'], rating: 0, sourceKey: 'A' },
  { id: '7', title: '紫色大丽花', mediaType: 'tv', genres: ['悬疑', '犯罪'], rating: 6.8, sourceKey: 'C' },
  { id: '8', title: '未评分影片', mediaType: 'movie', genres: ['喜剧'], rating: 0, sourceKey: 'B' }
];

test('类型多选取交集：同时满足全部已选类型', () => {
  const single = F.filterItems(items, { genres: ['科幻'] });
  assert.deepEqual(single.items.map(i => i.id), ['4', '5']);
  const inter = F.filterItems(items, { genres: ['科幻', '悬疑'] });
  assert.deepEqual(inter.items.map(i => i.id), ['4']);
  const empty = F.filterItems(items, { genres: ['科幻', '爱情'] });
  assert.equal(empty.items.length, 0);
});

test('评分下限 6+/7+/8+/9+ 为累计阈值（大于该分值，不是区间）', () => {
  assert.deepEqual(
    F.filterItems(items, { minRating: 6 }).items.map(i => i.id),
    ['1', '2', '4', '5', '7']
  );
  assert.deepEqual(
    F.filterItems(items, { minRating: 7 }).items.map(i => i.id),
    ['1', '4', '5']
  );
  assert.deepEqual(
    F.filterItems(items, { minRating: 8 }).items.map(i => i.id),
    ['1', '4', '5']
  );
  assert.deepEqual(
    F.filterItems(items, { minRating: 9 }).items.map(i => i.id),
    ['4', '5']
  );
  assert.equal(F.matchRating(6, 6), false);
  assert.equal(F.matchRating(6.1, 6), true);
  assert.equal(F.matchRating(9, 9), false);
  assert.equal(F.matchRating(9.1, 9), true);
  assert.equal(F.filterItems(items, { minRating: 9.5 }).items.length, 0);
});

test('关键词搜索：片名包含关键词即命中，过滤解说/番外等衍生内容', () => {
  assert.equal(F.strictTitleMatch('梦响年代', '梦响年代'), true);
  assert.equal(F.strictTitleMatch('梦响年代 全22集', '梦响年代'), true);
  assert.equal(F.strictTitleMatch('梦响年代', '梦响年代：番外篇'), false);
  assert.equal(F.strictTitleMatch('梦响年代', '梦响年代解说'), false);
  assert.equal(F.strictTitleMatch('梦响年代 番外', '梦响年代：番外篇'), true);
  assert.equal(F.strictTitleMatch('哈利波特', '哈利·波特与魔法石'), true);
  assert.equal(F.strictTitleMatch('哈利', '哈利·波特与魔法石'), true);
  assert.equal(F.strictTitleMatch('庆余年', '庆余年第二季'), true);
  assert.equal(F.strictTitleMatch('', '梦响年代'), false);
  assert.equal(F.looseTitleMatch('梦响年代', '梦响年代：番外篇'), true);
});

test('搜索严格模式可过滤无关结果并兼容模糊模式', () => {
  const strict = F.filterItems(items, { query: '梦响年代', strict: true });
  assert.deepEqual(strict.items.map(i => i.id), ['1']);
  const loose = F.filterItems(items, { query: '梦响年代', strict: false });
  assert.deepEqual(loose.items.map(i => i.id), ['1', '2', '3']);
  const withEpisode = F.filterItems(items, { query: '梦响年代 全22集', strict: true });
  assert.deepEqual(withEpisode.items.map(i => i.id), ['1']);
  const partial = F.filterItems(items, { query: '梦响', strict: true });
  assert.deepEqual(partial.items.map(i => i.id), ['1']);
  assert.equal(F.strictTitleMatch('梦响', '梦响年代'), true);
});

test('数据源显示定制与筛选组合', () => {
  const hidden = F.toggleSource(new Set(), 'A');
  assert.equal(hidden.has('A'), true);
  assert.equal(F.isSourceVisible('A', hidden), false);
  assert.equal(F.isSourceVisible('B', hidden), true);

  const res = F.filterItems(items, {
    genres: ['悬疑'], minRating: 6, hiddenSources: hidden
  });
  assert.deepEqual(res.items.map(i => i.id), ['4', '7']);
  assert.equal(res.counts.hiddenBySource, 3);
});

test('数据源自动归类：屏蔽无意义/非点播源，精选常用源', () => {
  const fty = require('../data/demo-catalog.json');
  const sources = [
    { key: 'cc', name: '请勿信视频中任何广告' },
    { key: 'MDrive', name: '🗂我的云盘┃配置' },
    { key: 'alllive', name: '🎮一直播┃直播' },
    { key: 'MTV1', name: '🎙️易听┃音乐' },
    { key: '少儿教育', name: '📚少儿┃教育' },
    { key: 'ZPan', name: '🎈盘搜┃四盘' },
    { key: '光影', name: '🌞光影┃不卡' },
    { key: '厂长', name: '📔厂长┃不卡' },
    { key: '糯米', name: '🍓糯米┃秒播' },
    { key: '玩偶', name: '👽玩偶哥哥┃4K弹幕' }
  ];
  assert.equal(F.isLowValueSource(sources[0]), true);
  assert.equal(F.isLowValueSource(sources[6]), false);
  assert.equal(F.isFeaturedCandidate(sources[6]), true);
  assert.equal(F.isFeaturedCandidate(sources[9]), true);

  const { hidden, featured } = F.classifySources(sources, { featuredLimit: 3 });
  assert.equal(hidden.size, 6);
  assert.equal(featured.size, 3);
  assert.deepEqual(Array.from(featured), ['光影', '厂长', '糯米']);
  assert.ok(fty.sources.length > 0);
});

test('数据源诊断：区分需绑定账号与非点播源，已绑定后解除失效判定', function () {
  var sources = [
    { key: 'MDrive', name: '🗂我的云盘┃配置', api: 'csp_MyDriveGuard' },
    { key: 'ZPan', name: '🎈盘搜┃四盘', api: 'csp_S_zpsGuard' },
    { key: '风云', name: '☁️风云┃多线', api: 'csp_FyGuard' },
    { key: 'alllive', name: '🎮一直播┃直播', api: 'csp_AllliveGuard' }
  ];
  assert.equal(F.diagnoseSource(sources[0]).reason, '需绑定网盘/账号');
  assert.equal(F.diagnoseSource(sources[3]).reason, '非点播/无意义');
  assert.equal(F.diagnoseSource(sources[2]).reason, '可用');

  var auto = F.classifySources(sources, { featuredLimit: 8 });
  assert.ok(auto.pendingAccount.has('MDrive'));
  assert.ok(auto.pendingAccount.has('ZPan'));
  assert.ok(auto.hidden.has('alllive'));
  assert.ok(!auto.hidden.has('风云'));

  var bound = F.classifySources(sources, { featuredLimit: 8, bound: new Set(['MDrive', 'ZPan']) });
  assert.equal(bound.pendingAccount.size, 0);
  assert.ok(!bound.hidden.has('MDrive'));
  assert.ok(!bound.hidden.has('ZPan'));

  var pinned = F.classifySources(sources, {
    featuredLimit: 8, customKeywords: new Set(['盘搜'])
  });
  assert.ok(pinned.pinned.has('ZPan') && pinned.featured.has('ZPan'));
  assert.ok(!pinned.hidden.has('ZPan'));

  var manual = F.classifySources(sources, {
    featuredLimit: 8, customKeywords: new Set(['盘搜']), manualHidden: new Set(['ZPan'])
  });
  assert.ok(manual.hidden.has('ZPan') && !manual.featured.has('ZPan'));

  const ftySources = JSON.parse(fs.readFileSync(require('node:path').join(__dirname, '../../fty.json'), 'utf8')).sites;
  assert.equal(F.classifySources(ftySources, { featuredLimit: 4 }).featured.size, 4);
  assert.equal(F.classifySources(ftySources, { featuredLimit: 12 }).featured.size, 12);
});
