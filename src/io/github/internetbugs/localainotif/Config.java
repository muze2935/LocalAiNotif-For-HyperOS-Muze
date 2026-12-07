package io.github.internetbugs.localainotif;

import android.os.Build;

import java.util.Locale;

public final class Config {
    public static final String AUTHORITY = "io.github.internetbugs.localainotif.provider";
    public static final String LOG_PROVIDER_AUTHORITY = "io.github.internetbugs.localainotif.logprovider";
    public static final String PREFS_NAME = "localai_notif_prefs";

    public static final String KEY_SUMMARIZE_SCREEN_ON = "summarize_screen_on";
    public static final String KEY_NOTIFICATION_THRESHOLD = "notification_threshold";
    public static final String KEY_WAIT_SECONDS = "wait_seconds";
    public static final boolean DEFAULT_SUMMARIZE_SCREEN_ON = true;
    public static final int DEFAULT_NOTIFICATION_THRESHOLD = 1;
    public static final int DEFAULT_WAIT_SECONDS = 0;
    public static final String KEY_MODEL_PATH = "model_path";
    static final String RECOMMENDED_MODEL_DIR = "qwen3.5-2b-mnn";
    public static final String DEFAULT_MODEL_PATH =
            "/data/user/0/io.github.internetbugs.localainotif/files/models/" + RECOMMENDED_MODEL_DIR;
    public static final String KEY_INFERENCE_ENGINE = "inference_engine";
    public static final String INFERENCE_BACKEND_MIMO = "mimo";
    public static final String INFERENCE_BACKEND_MNN = "mnn";
    public static final String DEFAULT_INFERENCE_ENGINE = INFERENCE_BACKEND_MNN;
    public static final String KEY_CLASSIFY_ENABLED = "classify_enabled";
    public static final boolean DEFAULT_CLASSIFY_ENABLED = true;
    public static final String KEY_PRIORITY_ENABLED = "priority_enabled";
    public static final boolean DEFAULT_PRIORITY_ENABLED = true;
    public static final String KEY_PROMOTION_FILTER = "promotion_filter";
    public static final boolean DEFAULT_PROMOTION_FILTER = false;
    public static final String KEY_RULES_IMPORTANT_PREFIX = "rule_important_";
    public static final String KEY_RULES_NOISE_PREFIX = "rule_noise_";
    /** 全局关键词规则（不区分应用），命中任一关键词即覆盖 AI 分类。 */
    public static final String KEY_RULES_GLOBAL_IMPORTANT = "rule_global_important";
    public static final String KEY_RULES_GLOBAL_NOISE = "rule_global_noise";
    static final String ACTION_PROMOTION_SETTINGS = "io.github.internetbugs.localainotif.PROMOTION_SETTINGS";
    public static final String KEY_REDUCE_ENABLED = "reduce_interruptions_enabled";
    public static final boolean DEFAULT_REDUCE_ENABLED = false;
    public static final String KEY_REDUCE_LOCK_SCREEN_ONLY = "reduce_lock_screen_only";
    public static final boolean DEFAULT_REDUCE_LOCK_SCREEN_ONLY = false;
    public static final String KEY_REDUCE_FILTER_ICONS = "reduce_filter_icons";
    public static final boolean DEFAULT_REDUCE_FILTER_ICONS = false;
    public static final String KEY_REDUCE_NORMAL_SOUNDS = "reduce_normal_sounds";
    public static final String KEY_REDUCE_VOLUME_SHORTCUT = "reduce_volume_shortcut";
    public static final boolean DEFAULT_REDUCE_VOLUME_SHORTCUT = true;
    static final String METHOD_SET_REDUCE_VOLUME_SHORTCUT = "set_reduce_volume_shortcut";
    static final String METHOD_SET_CONFIG = "set_config";
    static final String METHOD_SYNC_REDUCE_STATE = "sync_reduce_state";
    static final String METHOD_SET_MODEL_PATH = "set_model_path";
    static final String METHOD_RESET_ENGINE = "reset_engine";
    public static final String ACTION_CONFIG_CHANGED = "io.github.internetbugs.localainotif.CONFIG_CHANGED";

    public static final String KEY_MIN_LENGTH = "min_length";
    public static final String KEY_GROUP_SUMMARY = "group_summary";
    public static final boolean DEFAULT_GROUP_SUMMARY = true;
    static final String KEY_INCLUDE_ITEM_SUMMARIES = "include_item_summaries";
    static final String KEY_NOTIFICATION_RECAP = "notification_recap";
    static final boolean DEFAULT_NOTIFICATION_RECAP = false;
    public static final String KEY_RECAP_SCREEN_ON = "recap_screen_on";
    public static final boolean DEFAULT_RECAP_SCREEN_ON = true;
    public static final String KEY_RECAP_MIN_LENGTH = "recap_min_length";
    public static final int DEFAULT_RECAP_MIN_LENGTH = 80;
    static final int[] RECAP_MIN_LENGTH_OPTIONS = {50, 80, 120, 200};

    public static final String KEY_DOWNLOAD_SOURCE = "download_source";
    public static final String DOWNLOAD_SOURCE_MODELSCOPE = "modelscope";
    public static final String DOWNLOAD_SOURCE_HF_MIRROR = "hf_mirror";
    public static final String DOWNLOAD_SOURCE_HUGGINGFACE = "huggingface";
    public static final String DEFAULT_DOWNLOAD_SOURCE = DOWNLOAD_SOURCE_MODELSCOPE;
    public static final String KEY_WIFI_ONLY_DOWNLOAD = "wifi_only_download";
    public static final boolean DEFAULT_WIFI_ONLY_DOWNLOAD = true;
    public static final String KEY_ALWAYS_LOAD_MODEL = "always_load_model";
    public static final boolean DEFAULT_ALWAYS_LOAD_MODEL = true;
    public static final String KEY_INFERENCE_BACKEND = "inference_backend";
    public static final String BACKEND_AUTO = "auto";
    public static final String BACKEND_HEXAGON = "hexagon";
    public static final String BACKEND_VULKAN = "vulkan";
    public static final String BACKEND_CPU = "cpu";
    public static final String DEFAULT_INFERENCE_BACKEND = BACKEND_AUTO;
    static final String[] INFERENCE_BACKEND_OPTIONS = {
            BACKEND_AUTO, BACKEND_HEXAGON, BACKEND_VULKAN, BACKEND_CPU
    };
    public static final String KEY_SHOW_IN_SYSTEM_SETTINGS = "show_in_system_settings";
    public static final boolean DEFAULT_SHOW_IN_SYSTEM_SETTINGS = false;
    public static final String KEY_GLOW_STYLE = "glow_style";
    public static final String GLOW_STYLE_XIAOAI = "xiaoai";
    public static final String GLOW_STYLE_NEBULA = "nebula";
    public static final String DEFAULT_GLOW_STYLE = GLOW_STYLE_XIAOAI;
    public static final String ACTION_GLOW_STYLE_CHANGED = "io.github.internetbugs.localainotif.GLOW_STYLE_CHANGED";
    public static final String EXTRA_FROM_SYSTEM_SETTINGS = "localai_from_system_settings";
    public static final String LAUNCHER_ALIAS_CLASS = "io.github.internetbugs.localainotif.MainActivityLauncher";
    static final int MODULE_VERSION_CODE = 30;
    static final String MODULE_VERSION_NAME = "2.3.0";
    static final String KEY_MODEL_READY = "model_ready";
    static final String KEY_ENGINE_LOADED = "engine_loaded";
    static final String KEY_ENGINE_LOADING = "engine_loading";
    static final String KEY_ACTIVE_BACKEND = "active_backend";
    static final String KEY_HEXAGON_ARCH = "hexagon_arch";
    static final String KEY_HEXAGON_SUPPORTED = "hexagon_supported";
    static final String KEY_BACKEND_FALLBACK_REASON = "backend_fallback_reason";
    static final String KEY_SYSTEM_HOOK_ACTIVE = "system_hook_active";
    static final String KEY_SYSTEM_HOOK_VERSION_CODE = "system_hook_version_code";
    static final String KEY_SYSTEM_HOOK_FRAMEWORK = "system_hook_framework";
    static final String KEY_RESET_PRELOAD = "preload";
    static final String KEY_CLEAR_TRIPPED_BACKENDS = "clear_tripped_backends";
    static final String STATUS_RESTARTING = "2";
    static final int HEXAGON_ARCH_V75 = 0x75;
    static final int MIN_AUTO_HEXAGON_ARCH = 0x79;
    static final String METHOD_REPORT_HOOK_ACTIVE = "report_hook_active";
    static final String METHOD_BEGIN_LOG_EXPORT = "begin_log_export";
    static final String METHOD_REPORT_PROCESS_LOGS = "report_process_logs";
    static final String METHOD_FINISH_LOG_EXPORT = "finish_log_export";
    public static final String ACTION_PING_SYSTEM_HOOK = "io.github.internetbugs.localainotif.PING_SYSTEM_HOOK";
    public static final String ACTION_DUMP_LOGS = "io.github.internetbugs.localainotif.DUMP_LOGS";
    static final String EXTRA_LOG_REQUEST_ID = "localai_log_request_id";
    static final String KEY_LOG_REQUEST_ID = "log_request_id";
    static final String KEY_LOG_PROCESS = "log_process";
    static final String KEY_LOG_PID = "log_pid";
    static final String KEY_LOG_ENTRIES = "log_entries";
    static final String KEY_LOG_DROPPED = "log_dropped";
    static final String KEY_LOG_TEXT = "log_text";
    static final String KEY_INFERENCE_PID = "inference_pid";
    static final String KEY_INFERENCE_FILE_LOGS = "inference_file_logs";
    static final String KEY_INFERENCE_RING_LOGS = "inference_ring_logs";
    static final String KEY_INFERENCE_DIAGNOSTICS = "inference_diagnostics";
    static final String KEY_PROCESS_LOG_BUNDLE = "process_log_bundle";
    static final String ACTION_HOOK_STATE_CHANGED = "io.github.internetbugs.localainotif.HOOK_STATE_CHANGED";
    static final String ACTION_ENGINE_STATE_CHANGED = "io.github.internetbugs.localainotif.ENGINE_STATE_CHANGED";

    public static final int DEFAULT_MIN_LENGTH = 40;

    static String sanitizeGlowStyle(String raw) {
        return GLOW_STYLE_NEBULA.equals(raw) ? GLOW_STYLE_NEBULA : GLOW_STYLE_XIAOAI;
    }

    static boolean isXiaoAiGlow(String raw) {
        return !GLOW_STYLE_NEBULA.equals(raw);
    }

    static int sanitizeRecapMinLength(int value) {
        for (int option : RECAP_MIN_LENGTH_OPTIONS) {
            if (option == value) return option;
        }
        return DEFAULT_RECAP_MIN_LENGTH;
    }

    static String sanitizeInferenceEngine(String raw) {
        return isMimoBackend(raw) && supportsMimoBackend()
                ? INFERENCE_BACKEND_MIMO : DEFAULT_INFERENCE_ENGINE;
    }

    static boolean supportsMimoBackend() {
        return isXringDevice(Build.MANUFACTURER, Build.DEVICE,
                Build.SOC_MODEL, Build.HARDWARE, Build.BOARD);
    }

    static boolean isXringDevice(String manufacturer, String device, String... platformIds) {
        if (!"Xiaomi".equalsIgnoreCase(manufacturer)) return false;
        for (String platformId : platformIds) {
            if (platformId == null) continue;
            String id = platformId.trim().toLowerCase(Locale.ROOT);
            if (id.equals("o1_asic") || id.equals("o3")
                    || id.equals("xring") || id.startsWith("xring ")
                    || id.startsWith("xring_") || id.startsWith("xring-")
                    || id.startsWith("xiaomi xring ") || id.startsWith("玄戒")) {
                return true;
            }
        }
        // Known XRING devices can report generic platform IDs on some builds.
        if (device == null) return false;
        return switch (device) {
            case "dijun", "jinghu", "violin", "lhasa", "yingtian" -> true;
            default -> false;
        };
    }

    static boolean isMimoBackend(String raw) {
        return INFERENCE_BACKEND_MIMO.equals(raw);
    }

    static String sanitizeInferenceBackend(String raw) {
        if (BACKEND_HEXAGON.equals(raw) || BACKEND_VULKAN.equals(raw) || BACKEND_CPU.equals(raw)) {
            return raw;
        }
        return BACKEND_AUTO;
    }

    static String backendShortLabel(String backend) {
        return switch (sanitizeInferenceBackend(backend)) {
            case BACKEND_HEXAGON -> "Hexagon NPU";
            case BACKEND_VULKAN -> "Vulkan GPU";
            case BACKEND_CPU -> "CPU";
            default -> "自动";
        };
    }

    static boolean isHexagonAutoVerified(int arch) {
        return arch == HEXAGON_ARCH_V75 || arch >= MIN_AUTO_HEXAGON_ARCH;
    }

    static String formatActiveBackendLabel(String activeBackend, int hexagonArch) {
        if (activeBackend == null || activeBackend.isEmpty()) return "";
        return switch (activeBackend) {
            case BACKEND_HEXAGON -> hexagonArch > 0
                    ? String.format(java.util.Locale.ROOT, "Hexagon NPU (v%02x)", hexagonArch)
                    : "Hexagon NPU";
            case BACKEND_VULKAN -> "Vulkan GPU";
            case BACKEND_CPU -> "CPU";
            default -> activeBackend;
        };
    }

    private Config() {}
}
