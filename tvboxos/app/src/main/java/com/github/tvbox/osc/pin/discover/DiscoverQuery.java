package com.github.tvbox.osc.pin.discover;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * TMDB discover 不可变查询描述（由 {@link DiscoverFilterBuilder} 从筛选面板状态产出）。
 *
 * <p>所有维度按 TMDB 官方 discover 口径编码：
 * <ul>
 *   <li>题材多选 AND → {@code with_genres=18,9648}</li>
 *   <li>国家单选 / 华语 / 欧美 → {@code with_origin_country=US} 或 {@code CN|HK|TW} / 19 国 {@code |}</li>
 *   <li>「国外」→ 不传负向国家参数（实测被 TMDB 忽略），改由客户端逐条查 origin_country 剔除 CN/HK/TW</li>
 *   <li>「其它」→ 不传 with_origin_country，客户端按 31 国白名单剔除已知国家</li>
 *   <li>动画未勾选（默认不显示动画片）→ {@code without_genres} 追加 {@code 16}（OR NOT），
 *       电视剧频道合并为 {@code 16|10764|10767|10763}（纯竖线 OR NOT，逗号与竖线混用会被 TMDB 解析错）+ 客户端兜底</li>
 *   <li>动画位单独处理：已勾选 → {@code with_genres} 追加 {@code 16}（与其它已选题材逗号 AND，如 {@code 16,18}）
 *       + 客户端校验 {@code genre_ids} 含 16；未勾选 → 客户端校验不含 16</li>
 *   <li>国家维度服务端 {@code with_origin_country} 仅粗筛，客户端按 {@code origin_country} 精确判定</li>
 *   <li>年代 → 电影 {@code primary_release_date.gte/lte}、剧集 {@code first_air_date.gte/lte}</li>
 *   <li>评分多桶 → 单桶/多桶外框均用小数上界（6~6.999 / 7~7.999 / 8~8.999 / 9 以上仅 gte=9）+ 客户端桶谓词</li>
 * </ul>
 * {@link #signature()} 用于判定筛选条件变更并重建分页游标。
 */
public final class DiscoverQuery {

    public static final String PATH_MOVIE = "/discover/movie";
    public static final String PATH_TV = "/discover/tv";

    /** true = 电影（/discover/movie），false = 剧集（/discover/tv）。 */
    public final boolean movie;
    public final String path;
    public final String sortBy;
    /** TMDB with_genres，逗号分隔（AND 交集）。 */
    public final String withGenres;
    /** TMDB without_genres（未勾选动画排除 16 / TV 频道剔除综艺，竖线 OR NOT）。 */
    public final String withoutGenres;
    /** TMDB with_origin_country，竖线分隔（OR 并集）。 */
    public final String withOriginCountry;
    public final String dateGte;
    public final String dateLte;
    public final String voteGte;
    public final String voteLte;
    /** 筛选基准日（Asia/Shanghai 今天，yyyy-MM-dd）：日期上限一律不得超过该日。 */
    public final String asOfDate;
    /** 票数门槛（TMDB vote_count.gte）：剔除票数极少的冷门高分条目；0 表示不下发。 */
    public final int voteCountGte;
    /** 首屏（TMDB 第 1 页）服务端无结果时的降级门槛；>= voteCountGte 表示不降级。 */
    public final int fallbackVoteCountGte;
    /** 「国外」：客户端过滤 CN/HK/TW。 */
    public final boolean excludeCn;
    /** 综艺频道且另有题材多选：服务端走题材 AND，客户端校验综艺 genre 归属。 */
    public final boolean varietyChannel;
    /** 电视剧频道：客户端兜底剔除含 10764/10767/10763 的综艺条目。 */
    public final boolean excludeVariety;
    /** 「其它」地区：客户端按 31 国白名单排除已知国家。 */
    public final boolean onlyOtherCountry;
    /** 客户端国家精确校验白名单（单国 / 华语 CN|HK|TW / 欧美 19 国），origin_country 至少含其一。 */
    public final List<String> requiredCountryCodes;
    /** 动画位单独处理结果：0=不勾选（排除 16），1=已勾选（必须含 16）。 */
    public final int animationMode;
    /** 评分桶位图（bit0 6~7 / bit1 7~8 / bit2 8~9 / bit3 9+）。 */
    public final int scoreBuckets;
    /** 选项无法识别 → 返回空页，不查网络、不回退本地库。 */
    public final boolean impossible;
    private final String signature;

    private DiscoverQuery(Builder b) {
        this.movie = b.movie;
        this.path = b.movie ? PATH_MOVIE : PATH_TV;
        this.sortBy = b.sortBy;
        this.withGenres = b.withGenres;
        this.withoutGenres = b.withoutGenres;
        this.withOriginCountry = b.withOriginCountry;
        this.dateGte = b.dateGte;
        this.dateLte = b.dateLte;
        this.voteGte = b.voteGte;
        this.voteLte = b.voteLte;
        this.asOfDate = b.asOfDate;
        this.voteCountGte = b.voteCountGte;
        this.fallbackVoteCountGte = b.fallbackVoteCountGte;
        this.excludeCn = b.excludeCn;
        this.varietyChannel = b.varietyChannel;
        this.excludeVariety = b.excludeVariety;
        this.onlyOtherCountry = b.onlyOtherCountry;
        this.requiredCountryCodes = Collections.unmodifiableList(new ArrayList<>(b.requiredCountryCodes));
        this.animationMode = b.animationMode;
        this.scoreBuckets = b.scoreBuckets;
        this.impossible = b.impossible;
        this.signature = buildSignature(this);
    }

    public String signature() {
        return signature;
    }

    /**
     * 复制一份并替换票数门槛。供首屏降级后让游标后续页沿用同一降级门槛
     * （不改动 {@code baseSignature}，避免与界面侧重建的严格查询签名失配）。
     */
    public DiscoverQuery withVoteCountGte(int newVoteCountGte) {
        Builder b = new Builder();
        b.movie = movie;
        b.sortBy = sortBy;
        b.withGenres = withGenres;
        b.withoutGenres = withoutGenres;
        b.withOriginCountry = withOriginCountry;
        b.dateGte = dateGte;
        b.dateLte = dateLte;
        b.voteGte = voteGte;
        b.voteLte = voteLte;
        b.asOfDate = asOfDate;
        b.voteCountGte = newVoteCountGte;
        b.fallbackVoteCountGte = fallbackVoteCountGte;
        b.excludeCn = excludeCn;
        b.varietyChannel = varietyChannel;
        b.excludeVariety = excludeVariety;
        b.onlyOtherCountry = onlyOtherCountry;
        b.requiredCountryCodes = new ArrayList<>(requiredCountryCodes);
        b.animationMode = animationMode;
        b.scoreBuckets = scoreBuckets;
        b.impossible = impossible;
        return b.build();
    }

    /** 是否需要逐条补取 / 客户端校验 origin_country（任何国家维度精确校验均触发）。 */
    public boolean requiresOriginCountry() {
        return !requiredCountryCodes.isEmpty() || excludeCn || onlyOtherCountry;
    }

    /** 组装 TMDB discover 请求参数（不含 language/include_adult，由 TmdbClient.discover 统一追加）。 */
    public Map<String, String> params(int tmdbPage) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("page", String.valueOf(tmdbPage < 1 ? 1 : tmdbPage));
        p.put("sort_by", sortBy);
        putIf(p, "with_genres", withGenres);
        putIf(p, "without_genres", withoutGenres);
        putIf(p, "with_origin_country", withOriginCountry);
        putIf(p, movie ? "primary_release_date.gte" : "first_air_date.gte", dateGte);
        putIf(p, movie ? "primary_release_date.lte" : "first_air_date.lte", dateLte);
        putIf(p, "vote_average.gte", voteGte);
        putIf(p, "vote_average.lte", voteLte);
        if (voteCountGte > 0) p.put("vote_count.gte", String.valueOf(voteCountGte));
        return p;
    }

    private static void putIf(Map<String, String> p, String key, String val) {
        if (val != null && !val.isEmpty()) p.put(key, val);
    }

    private static String buildSignature(DiscoverQuery q) {
        StringBuilder sb = new StringBuilder();
        sb.append(q.movie ? "M" : "T").append('|')
                .append(q.sortBy).append('|')
                .append(q.withGenres).append('|')
                .append(q.withoutGenres).append('|')
                .append(q.withOriginCountry).append('|')
                .append(q.dateGte).append('|')
                .append(q.dateLte).append('|')
                .append(q.voteGte).append('|')
                .append(q.voteLte).append('|')
                .append(q.asOfDate).append('|')
                .append(q.voteCountGte).append('|')
                .append(q.excludeCn ? "1" : "0").append('|')
                .append(q.varietyChannel ? "1" : "0").append('|')
                .append(q.excludeVariety ? "1" : "0").append('|')
                .append(q.onlyOtherCountry ? "1" : "0").append('|')
                .append(Builder.join(q.requiredCountryCodes, ',')).append('|')
                .append(q.animationMode).append('|')
                .append(q.scoreBuckets).append('|')
                .append(q.impossible ? "1" : "0");
        return sb.toString();
    }

    /** 组装器（只在 Builder 构建期可变，产出后 DiscoverQuery 全程只读）。 */
    public static final class Builder {
        boolean movie = true;
        String sortBy = "popularity.desc";
        String withGenres = "";
        String withoutGenres = "";
        String withOriginCountry = "";
        String dateGte = "";
        String dateLte = "";
        String voteGte = "";
        String voteLte = "";
        String asOfDate = "";
        int voteCountGte;
        int fallbackVoteCountGte;
        boolean excludeCn;
        boolean varietyChannel;
        boolean excludeVariety;
        boolean onlyOtherCountry;
        List<String> requiredCountryCodes = new ArrayList<>();
        int animationMode;
        int scoreBuckets;
        boolean impossible;

        public Builder movie(boolean movie) {
            this.movie = movie;
            return this;
        }

        public Builder sortBy(String sortBy) {
            this.sortBy = sortBy == null ? "popularity.desc" : sortBy;
            return this;
        }

        /** 题材多选 AND（逗号分隔）。 */
        public Builder withGenres(List<Integer> ids) {
            this.withGenres = joinIds(ids, ',');
            return this;
        }

        /** 题材任一命中 OR（竖线分隔，如综艺频道 10764|10767|10763）。 */
        public Builder withGenresOr(List<Integer> ids) {
            this.withGenres = joinIds(ids, '|');
            return this;
        }

        /** 对当前 with_genres 追加 AND 条件（逗号分隔，如 {@code 16,18}）。 */
        public Builder withGenresAnd(int id) {
            if (id <= 0) return this;
            this.withGenres = this.withGenres.isEmpty() ? String.valueOf(id) : this.withGenres + "," + id;
            return this;
        }

        /** 排除任一命中（竖线 OR NOT，如 16|10764|10767|10763）；逗号与竖线混用会被 TMDB 解析错。 */
        public Builder withoutGenres(List<Integer> ids) {
            this.withoutGenres = joinIds(ids, '|');
            return this;
        }

        public Builder withOriginCountry(List<String> codes) {
            this.withOriginCountry = join(codes, '|');
            return this;
        }

        public Builder date(String gte, String lte) {
            this.dateGte = gte == null ? "" : gte;
            this.dateLte = lte == null ? "" : lte;
            return this;
        }

        public Builder vote(String gte, String lte) {
            this.voteGte = gte == null ? "" : gte;
            this.voteLte = lte == null ? "" : lte;
            return this;
        }

        /** 筛选基准日（yyyy-MM-dd，Asia/Shanghai）。 */
        public Builder asOfDate(String asOfDate) {
            this.asOfDate = asOfDate == null ? "" : asOfDate;
            return this;
        }

        /** 票数门槛：strict 为常规门槛，fallbackGte 为首屏无结果时的降级门槛。 */
        public Builder voteCount(int gte, int fallbackGte) {
            this.voteCountGte = Math.max(0, gte);
            this.fallbackVoteCountGte = Math.max(0, fallbackGte);
            return this;
        }

        public Builder excludeCn(boolean excludeCn) {
            this.excludeCn = excludeCn;
            return this;
        }

        public Builder varietyChannel(boolean varietyChannel) {
            this.varietyChannel = varietyChannel;
            return this;
        }

        public Builder excludeVariety(boolean excludeVariety) {
            this.excludeVariety = excludeVariety;
            return this;
        }

        public Builder onlyOtherCountry(boolean onlyOtherCountry) {
            this.onlyOtherCountry = onlyOtherCountry;
            return this;
        }

        /** 客户端 origin_country 精确校验白名单（单国 / 华语 / 欧美）。 */
        public Builder requiredOriginCountry(List<String> codes) {
            this.requiredCountryCodes.clear();
            if (codes != null) this.requiredCountryCodes.addAll(codes);
            return this;
        }

        /** 动画位单独处理结果：0=不勾选（排除 16），1=已勾选（必须含 16）。 */
        public Builder animationMode(int mode) {
            this.animationMode = mode == 1 ? 1 : 0;
            return this;
        }

        public Builder scoreBuckets(int scoreBuckets) {
            this.scoreBuckets = scoreBuckets;
            return this;
        }

        public Builder impossible(boolean impossible) {
            this.impossible = impossible;
            return this;
        }

        public DiscoverQuery build() {
            return new DiscoverQuery(this);
        }

        private static String joinIds(List<Integer> ids, char sep) {
            if (ids == null || ids.isEmpty()) return "";
            List<String> s = new ArrayList<>();
            for (Integer id : ids) {
                if (id != null && id > 0) s.add(String.valueOf(id));
            }
            return join(s, sep);
        }

        private static String join(List<String> items, char sep) {
            if (items == null || items.isEmpty()) return "";
            StringBuilder sb = new StringBuilder();
            for (String item : items) {
                if (item == null || item.isEmpty()) continue;
                if (sb.length() > 0) sb.append(sep);
                sb.append(item);
            }
            return sb.toString();
        }
    }
}
