package io.github.internetbugs.localainotif;

import android.app.Activity;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 最近通知标记页：按应用分组展示通知，点选重要程度后由 AI 自动提炼关键词，
 * 再经 provider 合并进对应应用的关键词规则，全程无需用户手动输入。
 */
public final class RecentNotificationsActivity extends Activity {
    private static final String CACHE_FILE_NAME = "recent_notifications.json";
    private static final String METHOD_DERIVE_RULE = "derive_rule";

    private final ExecutorService mWorker = Executors.newSingleThreadExecutor();

    private HyperSettingsUi.Palette mPalette;
    private LinearLayout mListContent;
    private int mLoadSequence;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        boolean isDark = HyperSettingsUi.applyTheme(this);
        super.onCreate(savedInstanceState);

        mPalette = HyperSettingsUi.Palette.of(isDark);
        HyperSettingsUi.configureEdgeToEdge(this, mPalette);
        setContentView(buildContentView());
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadNotifications();
    }

    @Override
    protected void onDestroy() {
        mLoadSequence++;
        mWorker.shutdownNow();
        super.onDestroy();
    }

    private View buildContentView() {
        HyperSettingsUi.PageShell shell = HyperSettingsUi.buildPageShell(
                this, mPalette, "通知标记", true);

        shell.content.addView(HyperSettingsUi.createSmallTitle(
                this, mPalette, "最近通知 · 按应用分组", 4));

        mListContent = new LinearLayout(this);
        mListContent.setOrientation(LinearLayout.VERTICAL);
        shell.content.addView(mListContent, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        shell.content.addView(HyperSettingsUi.createFooter(
                this,
                mPalette,
                "点选「重要」或「不重要」，AI 会从这条通知自动提炼关键词并追加到该应用规则，无需手动输入。"));
        return shell.root;
    }

    private void loadNotifications() {
        final int sequence = ++mLoadSequence;
        renderMessage("正在读取最近通知…");
        mWorker.execute(() -> {
            LoadResult result = readNotifications();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || sequence != mLoadSequence) return;
                if (result.errorMessage != null) {
                    renderMessage(result.errorMessage);
                } else if (result.items.isEmpty()) {
                    renderMessage("暂无通知，等收到通知后再来标记");
                } else {
                    renderNotifications(result.items);
                }
            });
        });
    }

    /** 后台读取并解析 engine 写入的缓存；文件不存在或为空时按空列表处理。 */
    private LoadResult readNotifications() {
        File cacheFile = new File(getFilesDir(), CACHE_FILE_NAME);
        if (!cacheFile.isFile() || cacheFile.length() == 0L) {
            return new LoadResult(new ArrayList<>(), null);
        }

        try {
            String json = Files.readString(cacheFile.toPath(), StandardCharsets.UTF_8);
            JSONArray array = new JSONArray(json);
            List<NotificationItem> items = new ArrayList<>();
            for (int i = 0; i < array.length(); i++) {
                JSONObject object = array.optJSONObject(i);
                if (object == null) continue;

                String packageName = object.optString("packageName", "").trim();
                if (packageName.isEmpty()) continue;
                String appLabel = object.optString("appLabel", "").trim();
                if (appLabel.isEmpty()) appLabel = packageName;

                items.add(new NotificationItem(
                        packageName,
                        appLabel,
                        object.optString("title", ""),
                        object.optString("text", ""),
                        object.optLong("timestamp", 0L)));
            }
            // 缓存约定为新到旧；再按时间稳定排序一次，避免异常数据打乱分组顺序。
            items.sort((left, right) -> Long.compare(right.timestamp, left.timestamp));
            return new LoadResult(items, null);
        } catch (IOException | JSONException | RuntimeException ignored) {
            return new LoadResult(new ArrayList<>(), "通知列表读取失败，请稍后重试");
        }
    }

    private void renderNotifications(List<NotificationItem> items) {
        mListContent.removeAllViews();

        Map<String, List<NotificationItem>> groups = new LinkedHashMap<>();
        for (NotificationItem item : items) {
            groups.computeIfAbsent(item.packageName, key -> new ArrayList<>()).add(item);
        }

        int groupIndex = 0;
        for (List<NotificationItem> group : groups.values()) {
            NotificationItem first = group.get(0);
            mListContent.addView(HyperSettingsUi.createSmallTitle(
                    this,
                    mPalette,
                    first.appLabel + " · " + group.size() + " 条",
                    groupIndex == 0 ? 0 : 18));

            LinearLayout card = HyperSettingsUi.createGroupCard(this, mPalette, 0);
            for (int i = 0; i < group.size(); i++) {
                card.addView(createNotificationRow(group.get(i)));
                if (i < group.size() - 1) {
                    card.addView(HyperSettingsUi.createInsetDivider(this, mPalette));
                }
            }
            mListContent.addView(card);
            groupIndex++;
        }
    }

    private View createNotificationRow(NotificationItem item) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(
                HyperSettingsUi.dp(this, 16),
                HyperSettingsUi.dp(this, 14),
                HyperSettingsUi.dp(this, 16),
                HyperSettingsUi.dp(this, 14));
        row.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView meta = new TextView(this);
        meta.setText(item.appLabel + " · " + formatTimestamp(item.timestamp));
        meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        meta.setTypeface(HyperSettingsUi.typeface(400));
        meta.setTextColor(mPalette.textTertiary);
        meta.setSingleLine(true);
        meta.setEllipsize(TextUtils.TruncateAt.END);
        meta.setIncludeFontPadding(false);
        row.addView(meta);

        TextView title = new TextView(this);
        title.setText(item.title.trim().isEmpty() ? "（无标题）" : item.title);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        title.setTypeface(HyperSettingsUi.typeface(500));
        title.setTextColor(mPalette.textPrimary);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setLineSpacing(HyperSettingsUi.dp(this, 2), 1f);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleLp.topMargin = HyperSettingsUi.dp(this, 6);
        row.addView(title, titleLp);

        TextView body = new TextView(this);
        body.setText(item.text.trim().isEmpty() ? "（无内容）" : item.text);
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        body.setTypeface(HyperSettingsUi.typeface(400));
        body.setTextColor(mPalette.textSecondary);
        body.setMaxLines(3);
        body.setEllipsize(TextUtils.TruncateAt.END);
        body.setLineSpacing(HyperSettingsUi.dp(this, 2), 1f);
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bodyLp.topMargin = HyperSettingsUi.dp(this, 5);
        row.addView(body, bodyLp);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actionsLp.topMargin = HyperSettingsUi.dp(this, 12);

        TextView importantButton = HyperSettingsUi.createCapsuleButton(
                this, mPalette, "重要", HyperSettingsUi.CapsuleStyle.PRIMARY_BLUE);
        TextView noiseButton = HyperSettingsUi.createCapsuleButton(
                this, mPalette, "不重要", HyperSettingsUi.CapsuleStyle.SECONDARY_GRAY);
        TextView[] actionButtons = {importantButton, noiseButton};

        importantButton.setContentDescription("将这条通知标记为重要");
        noiseButton.setContentDescription("将这条通知标记为不重要");
        importantButton.setOnClickListener(v -> onMarkClicked(item, true, actionButtons));
        noiseButton.setOnClickListener(v -> onMarkClicked(item, false, actionButtons));

        LinearLayout.LayoutParams importantLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        importantLp.setMarginEnd(HyperSettingsUi.dp(this, 10));
        actions.addView(importantButton, importantLp);
        actions.addView(noiseButton);
        row.addView(actions, actionsLp);
        return row;
    }

    private void onMarkClicked(NotificationItem item, boolean important, TextView[] actionButtons) {
        if (item.marking) return;
        item.marking = true;
        setActionsEnabled(actionButtons, false);
        Toast.makeText(this, "AI 正在提炼关键词…", Toast.LENGTH_SHORT).show();

        mWorker.execute(() -> {
            MarkOutcome outcome = performMark(item, important);
            runOnUiThread(() -> {
                item.marking = false;
                if (isFinishing() || isDestroyed()) return;
                setActionsEnabled(actionButtons, true);
                Toast.makeText(
                        this,
                        outcome.message,
                        outcome.success ? Toast.LENGTH_SHORT : Toast.LENGTH_LONG).show();
            });
        });
    }

    /** 后台完成 derive_rule、现有规则读取、关键词去重合并和 provider 写入。 */
    private MarkOutcome performMark(NotificationItem item, boolean important) {
        try {
            Bundle deriveArgs = new Bundle();
            deriveArgs.putString("package", item.packageName);
            deriveArgs.putString("title", item.title);
            deriveArgs.putString("body", item.text);
            deriveArgs.putBoolean("important", important);

            Bundle derived = getContentResolver().call(
                    HyperSettingsUi.PROVIDER, METHOD_DERIVE_RULE, null, deriveArgs);
            if (derived == null) {
                return MarkOutcome.failure("AI 提炼关键词失败，请稍后重试");
            }

            LinkedHashSet<String> derivedKeywords = new LinkedHashSet<>();
            ArrayList<String> rawKeywords = derived.getStringArrayList("keywords");
            if (rawKeywords != null) {
                for (String keyword : rawKeywords) {
                    addKeywordLines(derivedKeywords, keyword);
                }
            }
            if (derivedKeywords.isEmpty()) {
                return MarkOutcome.failure("AI 未提炼出有效关键词，请换一条通知重试");
            }

            Bundle config = getContentResolver().call(
                    HyperSettingsUi.PROVIDER, "get_config", null, null);
            if (config == null) {
                return MarkOutcome.failure("读取现有规则失败，请重试");
            }

            String ruleKey = (important
                    ? Config.KEY_RULES_IMPORTANT_PREFIX
                    : Config.KEY_RULES_NOISE_PREFIX) + item.packageName;
            LinkedHashSet<String> merged = new LinkedHashSet<>();
            addKeywordLines(merged, config.getString(ruleKey, ""));
            merged.addAll(derivedKeywords);

            Bundle delta = new Bundle();
            delta.putString(ruleKey, String.join("\n", merged));
            if (HyperSettingsUi.callSetConfig(this, delta) == null) {
                return MarkOutcome.failure("保存规则失败，请重试");
            }
            return MarkOutcome.success(
                    "已标记，AI提炼关键词：" + String.join("、", derivedKeywords));
        } catch (RuntimeException ignored) {
            return MarkOutcome.failure("标记失败，请稍后重试");
        }
    }

    /** 统一按行 trim、去空行并去重，兼容已有规则及 AI 返回的带换行关键词。 */
    private static void addKeywordLines(Set<String> target, String raw) {
        if (raw == null || raw.isEmpty()) return;
        for (String line : raw.split("\\r?\\n|\\r")) {
            String keyword = line.trim();
            if (!keyword.isEmpty()) target.add(keyword);
        }
    }

    private static void setActionsEnabled(TextView[] buttons, boolean enabled) {
        for (TextView button : buttons) {
            button.setEnabled(enabled);
            button.setAlpha(enabled ? 1f : 0.45f);
        }
    }

    private void renderMessage(String message) {
        mListContent.removeAllViews();
        LinearLayout card = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        TextView text = new TextView(this);
        text.setText(message);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        text.setTypeface(HyperSettingsUi.typeface(400));
        text.setTextColor(mPalette.textSecondary);
        text.setGravity(Gravity.CENTER);
        text.setPadding(
                HyperSettingsUi.dp(this, 20),
                HyperSettingsUi.dp(this, 32),
                HyperSettingsUi.dp(this, 20),
                HyperSettingsUi.dp(this, 32));
        card.addView(text, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        mListContent.addView(card);
    }

    private static String formatTimestamp(long timestamp) {
        if (timestamp <= 0L) return "时间未知";
        return DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM)
                .format(new Date(timestamp));
    }

    private static final class NotificationItem {
        final String packageName;
        final String appLabel;
        final String title;
        final String text;
        final long timestamp;
        boolean marking;

        NotificationItem(
                String packageName,
                String appLabel,
                String title,
                String text,
                long timestamp) {
            this.packageName = packageName;
            this.appLabel = appLabel;
            this.title = title;
            this.text = text;
            this.timestamp = timestamp;
        }
    }

    private static final class LoadResult {
        final List<NotificationItem> items;
        final String errorMessage;

        LoadResult(List<NotificationItem> items, String errorMessage) {
            this.items = items;
            this.errorMessage = errorMessage;
        }
    }

    private static final class MarkOutcome {
        final boolean success;
        final String message;

        private MarkOutcome(boolean success, String message) {
            this.success = success;
            this.message = message;
        }

        static MarkOutcome success(String message) {
            return new MarkOutcome(true, message);
        }

        static MarkOutcome failure(String message) {
            return new MarkOutcome(false, message);
        }
    }
}
