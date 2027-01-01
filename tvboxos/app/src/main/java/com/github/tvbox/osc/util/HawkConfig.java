package com.github.tvbox.osc.util;

import android.view.View;

import com.orhanobut.hawk.Hawk;

/**
 * @author pj567
 * @date :2020/12/23
 * @description:
 */
public class HawkConfig {
    public static final String API_URL = "api_url";
    public static final String EPG_URL = "epg_url";
    public static final String SHOW_PREVIEW = "show_preview";
    public static final String API_HISTORY = "api_history";
    public static final String API_LINE_LIST = "api_line_list";
    public static final String API_LINE_SOURCE = "api_line_source";
    public static final String LIVE_API_HISTORY = "live_api_history";
    public static final String EPG_HISTORY = "epg_history";
    public static final String HOME_API = "home_api";
    /** 用户主动选择的「主页模式」偏好（0=自有片单 / 1=站源主页（默认）），持久化；
     *  与隐藏入口解锁态 HiddenEntryPolicy / 旧 NEW_TVBOX_SETTINGS_UNLOCKED 完全独立，绝不混用。 */
    public static final String HOME_MODE = "home_mode";
    public static final int HOME_MODE_OWN = 0;
    public static final int HOME_MODE_SOURCE = 1;
    /** @deprecated v3.1.47 起废弃：8 连击只做进程内临时展开，永久不再隐藏仅由 {@link #API_CONFIGURED_ONCE} 决定；本键不再读写、不迁移。 */
    @Deprecated
    public static final String CONFIG_MENU_RESTORED = "config_menu_restored";
    /** 一旦输入过配置接口即写入 true（boolean，默认 false），永久不再隐藏前几行播放相关选项，重启不回落；清空地址也不回落。 */
    public static final String API_CONFIGURED_ONCE = "api_configured_once";
    public static final String DEFAULT_PARSE = "parse_default";
    public static final String DEBUG_OPEN = "debug_open";
    public static final String PARSE_WEBVIEW = "parse_webview"; // true 系统 false xwalk
    public static final String IJK_CODEC = "ijk_codec";
    public static final String PLAY_TYPE = "play_type";//1 ijk 2 exo 10 MXPlayer
    public static final String LIVE_PLAY_TYPE = "live_play_type";//1 ijk 2 exo 10 MXPlayer
    public static final String PLAY_RENDER = "play_render"; //0 texture 2
    public static final String PLAY_SCALE = "play_scale"; //0 texture 2
    public static final String LIVE_PLAY_SCALE = "live_play_scale";
    public static final String PLAY_TIME_STEP = "play_time_step"; //0 texture 2
    public static final String DOH_URL = "doh_url";
    public static final int DEFAULT_HOME_REC = 1;
    public static final String HOME_REC = "home_rec"; // 0 豆瓣热播 1 数据源推荐 2 历史
    public static final String HISTORY_NUM = "history_num";
    public static final String HISTORY_MERGE = "history_merge";
    // v3.1.4：新结果页固定 4 列影视网格 + 影人横条，本设置仅保留旧语义（对 TMDB 结果页不生效）
    public static final String SEARCH_VIEW = "search_view"; // 0 列表 1 缩略图
    public static final String LIVE_CHANNEL = "last_live_channel_name";
    public static final String LIVE_CHANNEL_REVERSE = "live_channel_reverse";
    public static final String LIVE_CROSS_GROUP = "live_cross_group";
    public static final String LIVE_CONNECT_TIMEOUT = "live_connect_timeout";
    public static final String LIVE_SHOW_NET_SPEED = "live_show_net_speed";
    public static final String LIVE_SHOW_RESOLUTION = "live_show_resolution";
    public static final String LIVE_SHOW_TIME = "live_show_time";
    public static final String FAST_SEARCH_MODE = "fast_search_mode";
    public static final String SUBTITLE_TEXT_SIZE = "subtitle_text_size";
    public static final String SUBTITLE_TIME_DELAY = "subtitle_time_delay";
    public static final String SUBTITLE_EXO_SCALE = "subtitle_exo_scale";
    public static final String SUBTITLE_EXO_POSITION = "subtitle_exo_position";
    public static final String SOURCES_FOR_SEARCH = "checked_sources_for_search";
    public static final String HOME_REC_STYLE = "home_rec_style";
    public static final String NOW_DATE = "now_date"; //当前日期
    public static final String REMOTE_TVBOX = "remote_tvbox_host";
    public static final String IJK_CACHE_PLAY = "ijk_cache_play";
    public static final String PLAYER_IS_LIVE = "player_is_live";
    public static final String DOH_JSON = "doh_json";
    public static final String LIVE_GROUP_INDEX = "live_group_index";
    public static final String LIVE_GROUP_LIST = "live_group_list";
    public static final String LIVE_API_URL = "live_api_url";
    public static final String M3U8_PURIFY = "m3u8_purify";
    public static final String AUTO_SWITCH_LINE = "auto_switch_line";
    public static final String SCREEN_DISPLAY = "screen_display";
    /** v3.1.34：点播屏显组合模式（1..4，避开 View.VISIBLE=0 / View.GONE=8） */
    public static final String SCREEN_DISPLAY_MODE = "screen_display_mode";
    public static final int MODE_OFF = 1;             // 关闭屏显
    public static final int MODE_TIME_ONLY = 2;       // 仅当前时间（系统时间 HH:mm）
    public static final int MODE_PROGRESS_ONLY = 3;   // 仅播放进度（当前进度/总时长）
    public static final int MODE_BOTH = 4;            // 当前时间 + 播放进度同时显示
    public static final String LIVE_WEB_HEADER = "live_web_header";
    public static final String DEFAULT_LOAD_LIVE = "DEFAULT_LOAD_LIVE";
    public static final String SEARCH_HISTORY = "search_history";
    public static final String DANMU_OPEN = "danmu_open";
    public static final String DANMU_MAX_LINE = "danmu_max_line";
    public static final String DANMU_SPEED = "danmu_speed";
    public static final String DANMU_ALPHA = "danmu_alpha";
    public static final String DANMU_SIZE_SCALE = "danmu_size_scale";
    public static final String DANMU_RANDOM_COLOR = "danmu_random_color";
    public static final String DANMU_API = "danmu_api";
    /** v3.1.24：NEW TVBOX 设置页首行解锁状态（全新安装隐藏配置入口，升级老用户自动解锁） */
    public static final String NEW_TVBOX_SETTINGS_UNLOCKED = "new_tvbox_settings_unlocked";

    // ===== v3.1.0 片库 / 元数据（Settings 可覆盖）=====
    /** 片库 API Base（默认 https://api.truegrid.cc.cd） */
    public static final String PIN_API_BASE = "pin_api_base";
    /** 题材字典缓存：channel -> {ts, items:[{id,name}]}（7 天 TTL） */
    public static final String PIN_GENRE_CACHE_V1 = "pin_genre_cache_v1";
    /** 上次所选频道：movie / series / variety / anime */
    public static final String PIN_FILTER_CHANNEL = "pin_filter_channel";
    /** TMDB API Base（默认 https://api.tmdb.org/3） */
    public static final String TMDB_API_BASE = "tmdb_api_base";
    /** TMDB Bearer Token 覆盖值（空则使用 BuildConfig.TMDB_TOKEN） */
    public static final String TMDB_TOKEN = "tmdb_token";
    /** TMDB 兜底总开关（false 时跳过第 ④ 步） */
    public static final String TMDB_ENABLED = "tmdb_enabled";
    /** v3.1.1 内置本地片库开关（默认 true；false 时回滚列表/搜索到旧路径） */
    public static final String PIN_LOCAL_LIB = "pin_local_lib";
    /** v3.1.3 搜索默认全部片源；true 时切回片库调试搜索（默认 false） */
    public static final String PIN_LIBRARY_SEARCH = "pin_library_search";

    public static boolean hotVodDelete;

    /**
     * 获取点播屏显模式，并在首次读取时把旧 {@link #SCREEN_DISPLAY} 一次性迁移到 {@link #SCREEN_DISPLAY_MODE}。
     * 旧 View.GONE(8) → {@link #MODE_OFF}，旧 View.VISIBLE(0) → {@link #MODE_BOTH}（信息量最接近，
     * 避免老用户升级后误判屏显丢失）；非法值或 Hawk 反序列化异常兜底 {@link #MODE_OFF}。
     * 迁移成功后删除旧键，避免重复迁移。
     */
    public static int getScreenDisplayMode() {
        try {
            int mode = Hawk.get(SCREEN_DISPLAY_MODE, -1);
            if (mode >= MODE_OFF && mode <= MODE_BOTH) {
                return mode;
            }
            int legacy = Hawk.get(SCREEN_DISPLAY, View.GONE);
            mode = legacy == View.VISIBLE ? MODE_BOTH : MODE_OFF;
            if (Hawk.put(SCREEN_DISPLAY_MODE, mode)) {
                try {
                    Hawk.delete(SCREEN_DISPLAY);
                } catch (Exception ignored) {
                }
            }
            return mode;
        } catch (Exception e) {
            return MODE_OFF;
        }
    }

    /**
     * 保存点播屏显模式，返回 Hawk 是否写入成功；仅合法模式 1..4 允许写入，成功后清理旧键。
     * 写入失败时返回 false，调用方需以 {@link #getScreenDisplayMode()} 的实际生效模式为准。
     */
    public static boolean setScreenDisplayMode(int mode) {
        try {
            if (mode < MODE_OFF || mode > MODE_BOTH) return false;
            boolean saved = Hawk.put(SCREEN_DISPLAY_MODE, mode);
            if (saved) {
                try {
                    Hawk.delete(SCREEN_DISPLAY);
                } catch (Exception ignored) {
                }
            }
            return saved;
        } catch (Exception e) {
            return false;
        }
    }
}
