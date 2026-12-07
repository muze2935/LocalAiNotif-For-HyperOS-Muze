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
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 通知规则统一页：每个应用一张卡片，顶部查看/删除关键词规则，下方标记最近通知。
 * AI 只负责从点选的通知提炼关键词，用户不需要手动输入。
 */
public final class RecentNotificationsActivity extends Activity {
    private static final String CACHE_FILE_NAME = "recent_notifications.json";
    private static final String METHOD_DERIVE_RULE = "derive_rule";
    private static final long DERIVE_TIMEOUT_SECONDS = 60L;

    /** 配置读写串行化，避免删除与提炼合并互相覆盖。 */
    private final ExecutorService mRuleWorker = Executors.newSingleThreadExecutor(
            runnable -> daemonThread(runnable, "notification-rule-io"));
    private final ExecutorService mMarkWorker = Executors.newCachedThreadPool(
            runnable -> daemonThread(runnable, "notification-rule-mark"));
    /** Binder 调用单独执行；UI 等待超时只放弃结果，不假设 Binder 可中断。 */
    private final ExecutorService mDeriveWorker = Executors.newCachedThreadPool(
            runnable -> daemonThread(runnable, "notification-rule-derive"));

    private HyperSettingsUi.Palette mPalette;
    private LinearLayout mListContent;
    private Map<String, AppGroup> mGroups = new LinkedHashMap<>();
    private int mLoadSequence;
    private boolean mDestroyed;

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
        loadPage();
    }

    @Override
    protected void onDestroy() {
        mDestroyed = true;
        mLoadSequence++;
        mRuleWorker.shutdownNow();
        mMarkWorker.shutdownNow();
        mDeriveWorker.shutdownNow();
        super.onDestroy();
    }

    private View buildContentView() {
        HyperSettingsUi.PageShell shell = HyperSettingsUi.buildPageShell(
                this, mPalette, "通知规则", true);

        shell.content.addView(HyperSettingsUi.createSmallTitle(
                this, mPalette, "关键词规则与最近通知 · 按应用分组", 4));

        mListContent = new LinearLayout(this);
        mListContent.setOrientation(LinearLayout.VERTICAL);
        shell.content.addView(mListContent, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        shell.content.addView(HyperSettingsUi.createFooter(
                this,
                mPalette,
                "点通知的「重要」或「不重要」即可由 AI 提炼关键词；关键词会立即显示在对应应用中，点标签末尾的 × 可删除。"));
        return shell.root;
    }

    private void loadPage() {
        final int sequence = ++mLoadSequence;
        renderMessage("正在读取通知规则…");
        mRuleWorker.execute(() -> {
            LoadResult result = readPage();
            runOnUiThread(() -> {
                if (!canUpdateUi(sequence)) return;
                if (result.errorMessage != null) {
                    renderMessage(result.errorMessage);
                } else if (result.groups.isEmpty()) {
                    renderMessage("暂无通知，等收到通知后再来标记");
                } else {
                    renderGroups(result.groups);
                }
            });
        });
    }

    /** 后台读取缓存和 provider 规则；文件不存在或为空时按空列表处理。 */
    private LoadResult readPage() {
        List<NotificationItem> items = new ArrayList<>();
        File cacheFile = new File(getFilesDir(), CACHE_FILE_NAME);
        if (cacheFile.isFile() && cacheFile.length() > 0L) {
            try {
                String json = Files.readString(cacheFile.toPath(), StandardCharsets.UTF_8);
                JSONArray array = new JSONArray(json);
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
                items.sort((left, right) -> Long.compare(right.timestamp, left.timestamp));
            } catch (IOException | JSONException | RuntimeException ignored) {
                return LoadResult.error("通知列表读取失败，请稍后重试");
            }
        }
        if (items.isEmpty()) return new LoadResult(new ArrayList<>(), null);

        Bundle config;
        try {
            config = getContentResolver().call(
                    HyperSettingsUi.PROVIDER, "get_config", null, null);
        } catch (RuntimeException ignored) {
            return LoadResult.error("关键词规则读取失败，请稍后重试");
        }
        if (config == null) return LoadResult.error("关键词规则读取失败，请稍后重试");

        Map<String, AppGroup> groups = new LinkedHashMap<>();
        for (NotificationItem item : items) {
            groups.computeIfAbsent(
                    item.packageName,
                    key -> new AppGroup(item.packageName, item.appLabel))
                    .notifications.add(item);
        }
        for (AppGroup group : groups.values()) {
            addKeywordLines(group.importantKeywords, config.getString(
                    Config.KEY_RULES_IMPORTANT_PREFIX + group.packageName, ""));
            addKeywordLines(group.noiseKeywords, config.getString(
                    Config.KEY_RULES_NOISE_PREFIX + group.packageName, ""));
        }
        return new LoadResult(new ArrayList<>(groups.values()), null);
    }

    private void renderGroups(List<AppGroup> groups) {
        mListContent.removeAllViews();
        mGroups = new LinkedHashMap<>();
        for (int i = 0; i < groups.size(); i++) {
            AppGroup group = groups.get(i);
            mGroups.put(group.packageName, group);
            LinearLayout card = createAppCard(group);
            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) cardLp.topMargin = HyperSettingsUi.dp(this, 14);
            mListContent.addView(card, cardLp);
        }
    }

    /** 应用卡片顺序：应用名 → 重要/不重要关键词标签 → 最近通知。 */
    private LinearLayout createAppCard(AppGroup group) {
        LinearLayout card = HyperSettingsUi.createGroupCard(this, mPalette, 0);

        TextView appName = new TextView(this);
        appName.setText(group.appLabel + " · " + group.notifications.size() + " 条最近通知");
        appName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        appName.setTypeface(HyperSettingsUi.typeface(600));
        appName.setTextColor(mPalette.textPrimary);
        appName.setSingleLine(true);
        appName.setEllipsize(TextUtils.TruncateAt.END);
        appName.setPadding(
                HyperSettingsUi.dp(this, 16),
                HyperSettingsUi.dp(this, 16),
                HyperSettingsUi.dp(this, 16),
                HyperSettingsUi.dp(this, 8));
        card.addView(appName, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        card.addView(createRuleSection(group, true));
        card.addView(createRuleSection(group, false));
        card.addView(HyperSettingsUi.createInsetDivider(this, mPalette));

        TextView recentTitle = new TextView(this);
        recentTitle.setText("最近通知 · 点选后自动提炼");
        recentTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        recentTitle.setTypeface(HyperSettingsUi.typeface(500));
        recentTitle.setTextColor(mPalette.textTertiary);
        recentTitle.setPadding(
                HyperSettingsUi.dp(this, 16),
                HyperSettingsUi.dp(this, 12),
                HyperSettingsUi.dp(this, 16),
                HyperSettingsUi.dp(this, 2));
        card.addView(recentTitle);

        for (int i = 0; i < group.notifications.size(); i++) {
            card.addView(createNotificationRow(group.notifications.get(i)));
            if (i < group.notifications.size() - 1) {
                card.addView(HyperSettingsUi.createInsetDivider(this, mPalette));
            }
        }
        return card;
    }

    private View createRuleSection(AppGroup group, boolean important) {
        LinearLayout section = new LinearLayout(this);
        section.setOrientation(LinearLayout.VERTICAL);

        TextView label = new TextView(this);
        label.setText((important ? "重要关键词" : "不重要关键词") + " · 点 × 删除");
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        label.setTypeface(HyperSettingsUi.typeface(500));
        label.setTextColor(important ? mPalette.accent : mPalette.textSecondary);
        label.setPadding(
                HyperSettingsUi.dp(this, 16),
                HyperSettingsUi.dp(this, 6),
                HyperSettingsUi.dp(this, 16),
                0);
        section.addView(label);

        ChipFlowLayout chips = new ChipFlowLayout(this);
        chips.setPadding(
                HyperSettingsUi.dp(this, 16),
                HyperSettingsUi.dp(this, 8),
                HyperSettingsUi.dp(this, 16),
                HyperSettingsUi.dp(this, 12));
        section.addView(chips, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (important) {
            group.importantChips = chips;
        } else {
            group.noiseChips = chips;
        }
        renderChipGroup(group, important);
        return section;
    }

    /** 只刷新对应规则组，提炼成功和删除后都无需整页手动刷新。 */
    private void renderChipGroup(AppGroup group, boolean important) {
        ChipFlowLayout container = important ? group.importantChips : group.noiseChips;
        if (container == null) return;
        container.removeAllViews();

        LinkedHashSet<String> keywords = important ? group.importantKeywords : group.noiseKeywords;
        if (keywords.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("暂无关键词，可点下方通知提炼");
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            empty.setTypeface(HyperSettingsUi.typeface(400));
            empty.setTextColor(mPalette.textTertiary);
            empty.setPadding(0, HyperSettingsUi.dp(this, 3), 0, HyperSettingsUi.dp(this, 3));
            container.addView(empty);
            return;
        }

        String ruleKey = ruleKey(group.packageName, important);
        for (String keyword : keywords) {
            TextView chip = HyperSettingsUi.createCapsuleButton(
                    this,
                    mPalette,
                    keyword + "  ×",
                    important
                            ? HyperSettingsUi.CapsuleStyle.SOFT_BLUE
                            : HyperSettingsUi.CapsuleStyle.SECONDARY_GRAY);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            chip.setContentDescription(
                    "删除" + (important ? "重要" : "不重要") + "关键词：" + keyword);
            boolean deleting = group.pendingDeletions.contains(deletionKey(ruleKey, keyword));
            chip.setEnabled(!deleting);
            chip.setAlpha(deleting ? 0.4f : 1f);
            chip.setOnClickListener(v -> onDeleteKeyword(group, important, keyword));
            container.addView(chip);
        }
    }

    private void onDeleteKeyword(AppGroup group, boolean important, String keyword) {
        String ruleKey = ruleKey(group.packageName, important);
        String deletionKey = deletionKey(ruleKey, keyword);
        if (!group.pendingDeletions.add(deletionKey)) return;
        renderChipGroup(group, important);

        mRuleWorker.execute(() -> {
            DeleteOutcome outcome = deleteKeyword(ruleKey, keyword);
            runOnUiThread(() -> {
                group.pendingDeletions.remove(deletionKey);
                if (!canUpdateUi()) return;
                AppGroup current = mGroups.get(group.packageName);
                if (current != null) {
                    if (outcome.success) {
                        setKeywords(current, important, outcome.keywords);
                    }
                    renderChipGroup(current, important);
                }
                Toast.makeText(
                        this,
                        outcome.success ? "已删除关键词：" + keyword : outcome.errorMessage,
                        outcome.success ? Toast.LENGTH_SHORT : Toast.LENGTH_LONG).show();
            });
        });
    }

    /** 执行删除前重读最新配置，只移除目标词，保留其他操作刚写入的关键词。 */
    private DeleteOutcome deleteKeyword(String ruleKey, String keyword) {
        try {
            Bundle config = getContentResolver().call(
                    HyperSettingsUi.PROVIDER, "get_config", null, null);
            if (config == null) return DeleteOutcome.failure("读取规则失败，删除未生效");

            LinkedHashSet<String> remaining = new LinkedHashSet<>();
            addKeywordLines(remaining, config.getString(ruleKey, ""));
            remaining.remove(keyword);
            Bundle delta = new Bundle();
            delta.putString(ruleKey, String.join("\n", remaining));
            if (HyperSettingsUi.callSetConfig(this, delta) == null) {
                return DeleteOutcome.failure("删除关键词失败，请重试");
            }
            return DeleteOutcome.success(remaining);
        } catch (RuntimeException ignored) {
            return DeleteOutcome.failure("删除关键词失败，请重试");
        }
    }

    private View createNotificationRow(NotificationItem item) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(
                HyperSettingsUi.dp(this, 16),
                HyperSettingsUi.dp(this, 12),
                HyperSettingsUi.dp(this, 16),
                HyperSettingsUi.dp(this, 14));

        TextView title = new TextView(this);
        title.setText(item.title.trim().isEmpty() ? "（无标题）" : item.title);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        title.setTypeface(HyperSettingsUi.typeface(500));
        title.setTextColor(mPalette.textPrimary);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setLineSpacing(HyperSettingsUi.dp(this, 2), 1f);
        row.addView(title);

        TextView body = new TextView(this);
        body.setText(item.text.trim().isEmpty() ? "（无内容）" : item.text);
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        body.setTypeface(HyperSettingsUi.typeface(400));
        body.setTextColor(mPalette.textSecondary);
        body.setMaxLines(3);
        body.setEllipsize(TextUtils.TruncateAt.END);
        body.setLineSpacing(HyperSettingsUi.dp(this, 2), 1f);
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bodyLp.topMargin = HyperSettingsUi.dp(this, 5);
        row.addView(body, bodyLp);

        TextView time = new TextView(this);
        time.setText(formatTimestamp(item.timestamp));
        time.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        time.setTypeface(HyperSettingsUi.typeface(400));
        time.setTextColor(mPalette.textTertiary);
        LinearLayout.LayoutParams timeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        timeLp.topMargin = HyperSettingsUi.dp(this, 5);
        row.addView(time, timeLp);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actionsLp.topMargin = HyperSettingsUi.dp(this, 10);

        TextView status = new TextView(this);
        status.setText("提炼中…");
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        status.setTypeface(HyperSettingsUi.typeface(400));
        status.setTextColor(mPalette.accent);
        status.setSingleLine(true);
        status.setVisibility(View.GONE);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        statusLp.setMarginEnd(HyperSettingsUi.dp(this, 8));
        actions.addView(status, statusLp);

        TextView importantButton = HyperSettingsUi.createCapsuleButton(
                this, mPalette, "重要", HyperSettingsUi.CapsuleStyle.PRIMARY_BLUE);
        TextView noiseButton = HyperSettingsUi.createCapsuleButton(
                this, mPalette, "不重要", HyperSettingsUi.CapsuleStyle.SECONDARY_GRAY);
        LinearLayout.LayoutParams importantLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        importantLp.setMarginEnd(HyperSettingsUi.dp(this, 10));
        actions.addView(importantButton, importantLp);
        actions.addView(noiseButton);
        row.addView(actions, actionsLp);

        RowBinding binding = new RowBinding(importantButton, noiseButton, status);
        item.activeRow = binding;
        importantButton.setContentDescription("将这条通知标记为重要");
        noiseButton.setContentDescription("将这条通知标记为不重要");
        importantButton.setOnClickListener(v -> onMarkClicked(item, true, binding));
        noiseButton.setOnClickListener(v -> onMarkClicked(item, false, binding));
        setRowBusy(binding, item.marking);
        return row;
    }

    private void onMarkClicked(NotificationItem item, boolean important, RowBinding binding) {
        if (item.marking) return;
        item.marking = true;
        final int operation = ++item.markSequence;
        setRowBusy(binding, true);

        Bundle deriveArgs = new Bundle();
        deriveArgs.putString("package", item.packageName);
        deriveArgs.putString("title", item.title);
        deriveArgs.putString("body", item.text);
        deriveArgs.putBoolean("important", important);

        Future<Bundle> deriveFuture = mDeriveWorker.submit(() -> getContentResolver().call(
                HyperSettingsUi.PROVIDER, METHOD_DERIVE_RULE, null, deriveArgs));
        mMarkWorker.execute(() -> {
            Bundle derived;
            try {
                derived = deriveFuture.get(DERIVE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            } catch (TimeoutException ignored) {
                deriveFuture.cancel(true);
                postMarkFailure(item, operation, binding, "模型加载较慢或超时，请稍后重试");
                return;
            } catch (InterruptedException ignored) {
                deriveFuture.cancel(true);
                Thread.currentThread().interrupt();
                postMarkFailure(item, operation, binding, "提炼已取消，请重试");
                return;
            } catch (ExecutionException ignored) {
                Throwable cause = ignored.getCause();
                String detail = cause == null ? "" : String.valueOf(cause.getMessage()).trim();
                postMarkFailure(
                        item,
                        operation,
                        binding,
                        detail.isEmpty() ? "AI 提炼关键词失败，请稍后重试" : "AI 提炼失败：" + detail);
                return;
            } catch (RuntimeException ignored) {
                deriveFuture.cancel(true);
                postMarkFailure(item, operation, binding, "AI 提炼关键词失败，请稍后重试");
                return;
            }

            LinkedHashSet<String> keywords = extractKeywords(derived);
            if (keywords.isEmpty()) {
                postMarkFailure(item, operation, binding, deriveErrorMessage(derived));
                return;
            }

            // 提炼已在限定时间内完成；写规则仍走串行配置线程，避免覆盖删除操作。
            mRuleWorker.execute(() -> {
                SaveOutcome outcome = saveDerivedKeywords(
                        item.packageName, important, keywords);
                runOnUiThread(() -> {
                    if (!canUpdateUi()) return;
                    finishMark(item, operation, binding);
                    if (!outcome.success) {
                        Toast.makeText(this, outcome.errorMessage, Toast.LENGTH_LONG).show();
                        return;
                    }
                    AppGroup current = mGroups.get(item.packageName);
                    if (current != null) {
                        setKeywords(current, important, outcome.mergedKeywords);
                        renderChipGroup(current, important);
                    }
                    Toast.makeText(
                            this,
                            "已提炼：" + String.join("、", keywords),
                            Toast.LENGTH_SHORT).show();
                });
            });
        });
    }

    private SaveOutcome saveDerivedKeywords(
            String packageName, boolean important, LinkedHashSet<String> derivedKeywords) {
        try {
            Bundle config = getContentResolver().call(
                    HyperSettingsUi.PROVIDER, "get_config", null, null);
            if (config == null) return SaveOutcome.failure("读取现有规则失败，请重试");

            String ruleKey = ruleKey(packageName, important);
            LinkedHashSet<String> merged = new LinkedHashSet<>();
            addKeywordLines(merged, config.getString(ruleKey, ""));
            merged.addAll(derivedKeywords);
            Bundle delta = new Bundle();
            delta.putString(ruleKey, String.join("\n", merged));
            if (HyperSettingsUi.callSetConfig(this, delta) == null) {
                return SaveOutcome.failure("保存提炼关键词失败，请重试");
            }
            return SaveOutcome.success(merged);
        } catch (RuntimeException ignored) {
            return SaveOutcome.failure("保存提炼关键词失败，请重试");
        }
    }

    private void postMarkFailure(
            NotificationItem item, int operation, RowBinding binding, String message) {
        runOnUiThread(() -> {
            if (!canUpdateUi()) return;
            finishMark(item, operation, binding);
            Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        });
    }

    private void finishMark(NotificationItem item, int operation, RowBinding binding) {
        if (item.markSequence != operation) return;
        item.marking = false;
        if (item.activeRow == binding) setRowBusy(binding, false);
    }

    private static void setRowBusy(RowBinding binding, boolean busy) {
        binding.importantButton.setEnabled(!busy);
        binding.noiseButton.setEnabled(!busy);
        binding.importantButton.setAlpha(busy ? 0.45f : 1f);
        binding.noiseButton.setAlpha(busy ? 0.45f : 1f);
        binding.status.setVisibility(busy ? View.VISIBLE : View.GONE);
    }

    private static LinkedHashSet<String> extractKeywords(Bundle derived) {
        LinkedHashSet<String> keywords = new LinkedHashSet<>();
        if (derived == null) return keywords;
        ArrayList<String> rawKeywords = derived.getStringArrayList("keywords");
        if (rawKeywords != null) {
            for (String keyword : rawKeywords) addKeywordLines(keywords, keyword);
        }
        return keywords;
    }

    private static String deriveErrorMessage(Bundle derived) {
        if (derived != null) {
            String message = derived.getString("message", "").trim();
            if (!message.isEmpty()) return "提炼失败：" + message;
        }
        return "AI 未提炼出有效关键词，请换一条通知重试";
    }

    private static void setKeywords(
            AppGroup group, boolean important, Set<String> keywords) {
        LinkedHashSet<String> target = important ? group.importantKeywords : group.noiseKeywords;
        target.clear();
        target.addAll(keywords);
    }

    private static String ruleKey(String packageName, boolean important) {
        return (important
                ? Config.KEY_RULES_IMPORTANT_PREFIX
                : Config.KEY_RULES_NOISE_PREFIX) + packageName;
    }

    private static String deletionKey(String ruleKey, String keyword) {
        return ruleKey + "\n" + keyword;
    }

    /** 统一按行 trim、去空行并去重，兼容已有规则及 AI 返回的带换行关键词。 */
    private static void addKeywordLines(Set<String> target, String raw) {
        if (raw == null || raw.isEmpty()) return;
        for (String line : raw.split("\\r?\\n|\\r")) {
            String keyword = line.trim();
            if (!keyword.isEmpty()) target.add(keyword);
        }
    }

    private void renderMessage(String message) {
        mGroups = new LinkedHashMap<>();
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

    private boolean canUpdateUi() {
        return !mDestroyed && !isFinishing() && !isDestroyed();
    }

    private boolean canUpdateUi(int sequence) {
        return canUpdateUi() && sequence == mLoadSequence;
    }

    private static String formatTimestamp(long timestamp) {
        if (timestamp <= 0L) return "时间未知";
        return DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM)
                .format(new Date(timestamp));
    }

    private static Thread daemonThread(Runnable runnable, String name) {
        Thread thread = new Thread(runnable, name);
        thread.setDaemon(true);
        return thread;
    }

    /** 轻量流式布局，让关键词标签自动换行且无需第三方组件。 */
    private static final class ChipFlowLayout extends ViewGroup {
        private final int mHorizontalSpacing;
        private final int mVerticalSpacing;

        ChipFlowLayout(Activity activity) {
            super(activity);
            mHorizontalSpacing = HyperSettingsUi.dp(activity, 8);
            mVerticalSpacing = HyperSettingsUi.dp(activity, 8);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int availableWidth = Math.max(0, MeasureSpec.getSize(widthMeasureSpec)
                    - getPaddingLeft() - getPaddingRight());
            int lineWidth = 0;
            int lineHeight = 0;
            int contentWidth = 0;
            int contentHeight = 0;

            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (child.getVisibility() == View.GONE) continue;
                measureChild(child, widthMeasureSpec, heightMeasureSpec);
                int childWidth = child.getMeasuredWidth();
                int childHeight = child.getMeasuredHeight();
                if (lineWidth > 0
                        && lineWidth + mHorizontalSpacing + childWidth > availableWidth) {
                    contentWidth = Math.max(contentWidth, lineWidth);
                    contentHeight += lineHeight + mVerticalSpacing;
                    lineWidth = 0;
                    lineHeight = 0;
                }
                if (lineWidth > 0) lineWidth += mHorizontalSpacing;
                lineWidth += childWidth;
                lineHeight = Math.max(lineHeight, childHeight);
            }
            contentWidth = Math.max(contentWidth, lineWidth);
            contentHeight += lineHeight;

            int desiredWidth = contentWidth + getPaddingLeft() + getPaddingRight();
            int desiredHeight = contentHeight + getPaddingTop() + getPaddingBottom();
            setMeasuredDimension(
                    resolveSize(desiredWidth, widthMeasureSpec),
                    resolveSize(desiredHeight, heightMeasureSpec));
        }

        @Override
        protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            int x = getPaddingLeft();
            int y = getPaddingTop();
            int lineHeight = 0;
            int rightEdge = right - left - getPaddingRight();
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (child.getVisibility() == View.GONE) continue;
                int childWidth = child.getMeasuredWidth();
                int childHeight = child.getMeasuredHeight();
                if (x > getPaddingLeft() && x + childWidth > rightEdge) {
                    x = getPaddingLeft();
                    y += lineHeight + mVerticalSpacing;
                    lineHeight = 0;
                }
                child.layout(x, y, x + childWidth, y + childHeight);
                x += childWidth + mHorizontalSpacing;
                lineHeight = Math.max(lineHeight, childHeight);
            }
        }

        @Override
        protected ViewGroup.LayoutParams generateDefaultLayoutParams() {
            return new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private static final class AppGroup {
        final String packageName;
        final String appLabel;
        final List<NotificationItem> notifications = new ArrayList<>();
        final LinkedHashSet<String> importantKeywords = new LinkedHashSet<>();
        final LinkedHashSet<String> noiseKeywords = new LinkedHashSet<>();
        final Set<String> pendingDeletions = new LinkedHashSet<>();
        ChipFlowLayout importantChips;
        ChipFlowLayout noiseChips;

        AppGroup(String packageName, String appLabel) {
            this.packageName = packageName;
            this.appLabel = appLabel;
        }
    }

    private static final class NotificationItem {
        final String packageName;
        final String appLabel;
        final String title;
        final String text;
        final long timestamp;
        boolean marking;
        int markSequence;
        RowBinding activeRow;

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

    private static final class RowBinding {
        final TextView importantButton;
        final TextView noiseButton;
        final TextView status;

        RowBinding(TextView importantButton, TextView noiseButton, TextView status) {
            this.importantButton = importantButton;
            this.noiseButton = noiseButton;
            this.status = status;
        }
    }

    private static final class LoadResult {
        final List<AppGroup> groups;
        final String errorMessage;

        LoadResult(List<AppGroup> groups, String errorMessage) {
            this.groups = groups;
            this.errorMessage = errorMessage;
        }

        static LoadResult error(String message) {
            return new LoadResult(new ArrayList<>(), message);
        }
    }

    private static final class DeleteOutcome {
        final boolean success;
        final LinkedHashSet<String> keywords;
        final String errorMessage;

        private DeleteOutcome(
                boolean success, LinkedHashSet<String> keywords, String errorMessage) {
            this.success = success;
            this.keywords = keywords;
            this.errorMessage = errorMessage;
        }

        static DeleteOutcome success(LinkedHashSet<String> keywords) {
            return new DeleteOutcome(true, keywords, null);
        }

        static DeleteOutcome failure(String message) {
            return new DeleteOutcome(false, new LinkedHashSet<>(), message);
        }
    }

    private static final class SaveOutcome {
        final boolean success;
        final LinkedHashSet<String> mergedKeywords;
        final String errorMessage;

        private SaveOutcome(
                boolean success, LinkedHashSet<String> mergedKeywords, String errorMessage) {
            this.success = success;
            this.mergedKeywords = mergedKeywords;
            this.errorMessage = errorMessage;
        }

        static SaveOutcome success(LinkedHashSet<String> keywords) {
            return new SaveOutcome(true, keywords, null);
        }

        static SaveOutcome failure(String message) {
            return new SaveOutcome(false, new LinkedHashSet<>(), message);
        }
    }
}
