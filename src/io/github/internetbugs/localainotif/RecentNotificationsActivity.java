package io.github.internetbugs.localainotif;

import android.app.Activity;
import android.content.Intent;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 通知标记页：统一的最近通知列表（按时间倒序，不按应用分组）。
 *
 * <p>看到判错的通知，点「重要 / 不重要」，AI 自动提炼该条通知的关键词并写入
 * <b>全局</b>关键词规则（{@link Config#KEY_RULES_GLOBAL_IMPORTANT} /
 * {@link Config#KEY_RULES_GLOBAL_NOISE}）。之后任何应用的通知命中关键词都会被
 * 自动归类。大部分靠 AI 自动分类，这里只用来纠正个别判错的。规则集中在二级页管理。</p>
 */
public final class RecentNotificationsActivity extends Activity {
    private static final String CACHE_FILE_NAME = "recent_notifications.json";
    private static final String METHOD_DERIVE_RULE = "derive_rule";
    private static final long DERIVE_TIMEOUT_SECONDS = 60L;

    private final ExecutorService mRuleWorker = Executors.newSingleThreadExecutor(
            runnable -> daemonThread(runnable, "notification-rule-io"));
    private final ExecutorService mMarkWorker = Executors.newCachedThreadPool(
            runnable -> daemonThread(runnable, "notification-rule-mark"));
    private final ExecutorService mDeriveWorker = Executors.newCachedThreadPool(
            runnable -> daemonThread(runnable, "notification-rule-derive"));

    private HyperSettingsUi.Palette mPalette;
    private LinearLayout mListContent;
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
                this, mPalette, "通知标记", true);

        TextView hint = new TextView(this);
        hint.setText("看到判错的通知，点下方「重要 / 不重要」，AI 自动提炼这类通知的关键词，以后同类通知自动归类。大部分靠 AI 自动分类，这里只用来纠正个别。");
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        hint.setTypeface(HyperSettingsUi.typeface(400));
        hint.setTextColor(mPalette.textSecondary);
        hint.setLineSpacing(HyperSettingsUi.dp(this, 3), 1f);
        hint.setPadding(
                HyperSettingsUi.dp(this, 20), HyperSettingsUi.dp(this, 4),
                HyperSettingsUi.dp(this, 20), HyperSettingsUi.dp(this, 12));
        shell.content.addView(hint);

        LinearLayout manageCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        HyperSettingsUi.NavRowParts manageRow = HyperSettingsUi.createNavRow(
                this, mPalette, "关键词规则",
                "查看、编辑或清空已提炼的全局关键词。", "管理", false, false, true);
        manageRow.row.setOnClickListener(v ->
                startActivity(new Intent(this, AppRulesActivity.class)));
        manageCard.addView(manageRow.row);
        shell.content.addView(manageCard);

        shell.content.addView(HyperSettingsUi.createSmallTitle(this, mPalette, "最近通知", 20));

        mListContent = new LinearLayout(this);
        mListContent.setOrientation(LinearLayout.VERTICAL);
        shell.content.addView(mListContent, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        shell.content.addView(HyperSettingsUi.createFooter(
                this, mPalette, "关键词对全部应用生效。想单独给某个应用配规则，可在关键词规则里按应用区分。"));
        return shell.root;
    }

    private void loadPage() {
        final int sequence = ++mLoadSequence;
        renderMessage("正在读取通知…");
        mRuleWorker.execute(() -> {
            List<NotificationItem> items;
            String error = null;
            try {
                items = readNotifications();
            } catch (IOException | JSONException | RuntimeException e) {
                items = new ArrayList<>();
                error = "通知列表读取失败，请稍后重试";
            }
            final String err = error;
            final List<NotificationItem> result = items;
            runOnUiThread(() -> {
                if (mDestroyed || sequence != mLoadSequence) return;
                if (err != null) {
                    renderMessage(err);
                } else if (result.isEmpty()) {
                    renderMessage("暂无通知，等收到通知后再来标记");
                } else {
                    renderList(result);
                }
            });
        });
    }

    /** 后台读取最近通知缓存，按时间倒序返回统一列表（不分组）。 */
    private List<NotificationItem> readNotifications() throws IOException, JSONException {
        List<NotificationItem> items = new ArrayList<>();
        File cacheFile = new File(getFilesDir(), CACHE_FILE_NAME);
        if (cacheFile.isFile() && cacheFile.length() > 0L) {
            String json = Files.readString(cacheFile.toPath(), StandardCharsets.UTF_8);
            JSONArray array = new JSONArray(json);
            for (int i = 0; i < array.length(); i++) {
                JSONObject object = array.optJSONObject(i);
                if (object == null) continue;
                String packageName = object.optString("packageName", "").trim();
                if (packageName.isEmpty()) continue;
                String appLabel = resolveAppLabel(packageName, object.optString("appLabel", "").trim());
                if (appLabel.isEmpty()) appLabel = packageName;
                items.add(new NotificationItem(
                        packageName, appLabel,
                        object.optString("title", ""),
                        object.optString("text", ""),
                        object.optLong("timestamp", 0L)));
            }
            items.sort((left, right) -> Long.compare(right.timestamp, left.timestamp));
        }
        return items;
    }

    private void renderMessage(String message) {
        mListContent.removeAllViews();
        TextView text = new TextView(this);
        text.setText(message);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        text.setTypeface(HyperSettingsUi.typeface(400));
        text.setTextColor(mPalette.textSecondary);
        text.setGravity(Gravity.CENTER);
        text.setPadding(0, HyperSettingsUi.dp(this, 40), 0, HyperSettingsUi.dp(this, 40));
        mListContent.addView(text);
    }

    private void renderList(List<NotificationItem> items) {
        mListContent.removeAllViews();
        for (int i = 0; i < items.size(); i++) {
            View card = createNotificationCard(items.get(i));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.topMargin = HyperSettingsUi.dp(this, 12);
            mListContent.addView(card, lp);
        }
    }

    /** 单条通知卡片：应用名·时间 / 标题 / 内容 / 重要·不重要按钮。 */
    private View createNotificationCard(NotificationItem item) {
        LinearLayout card = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        int padH = HyperSettingsUi.dp(this, 16);

        TextView meta = new TextView(this);
        String time = formatTimestamp(item.timestamp);
        meta.setText(item.appLabel + (time.isEmpty() ? "" : "  ·  " + time));
        meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        meta.setTypeface(HyperSettingsUi.typeface(500));
        meta.setTextColor(mPalette.accent);
        meta.setSingleLine(true);
        meta.setEllipsize(TextUtils.TruncateAt.END);
        meta.setPadding(padH, HyperSettingsUi.dp(this, 12), padH, 0);
        card.addView(meta);

        TextView title = new TextView(this);
        title.setText(item.title.trim().isEmpty() ? "（无标题）" : item.title);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        title.setTypeface(HyperSettingsUi.typeface(500));
        title.setTextColor(mPalette.textPrimary);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setLineSpacing(HyperSettingsUi.dp(this, 2), 1f);
        title.setPadding(padH, HyperSettingsUi.dp(this, 4), padH, 0);
        card.addView(title);

        TextView body = new TextView(this);
        body.setText(item.text.trim().isEmpty() ? "（无内容）" : item.text);
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        body.setTypeface(HyperSettingsUi.typeface(400));
        body.setTextColor(mPalette.textSecondary);
        body.setMaxLines(3);
        body.setEllipsize(TextUtils.TruncateAt.END);
        body.setLineSpacing(HyperSettingsUi.dp(this, 2), 1f);
        body.setPadding(padH, HyperSettingsUi.dp(this, 4), padH, 0);
        card.addView(body);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        actions.setPadding(padH, HyperSettingsUi.dp(this, 10), padH, HyperSettingsUi.dp(this, 14));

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
        card.addView(actions);

        RowBinding binding = new RowBinding(importantButton, noiseButton, status);
        item.activeRow = binding;
        importantButton.setContentDescription("将这条通知标记为重要");
        noiseButton.setContentDescription("将这条通知标记为不重要");
        importantButton.setOnClickListener(v -> onMarkClicked(item, true, binding));
        noiseButton.setOnClickListener(v -> onMarkClicked(item, false, binding));
        setRowBusy(binding, item.marking);
        return card;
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
                postMarkFailure(item, operation, binding,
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

            mRuleWorker.execute(() -> {
                SaveOutcome outcome = saveDerivedKeywords(important, keywords);
                runOnUiThread(() -> {
                    if (mDestroyed) return;
                    finishMark(item, operation, binding);
                    if (!outcome.success) {
                        Toast.makeText(this, outcome.errorMessage, Toast.LENGTH_LONG).show();
                        return;
                    }
                    Toast.makeText(this, "已提炼：" + String.join("、", keywords),
                            Toast.LENGTH_SHORT).show();
                });
            });
        });
    }

    /** 把提炼出的关键词合并进全局规则（不区分应用）。 */
    private SaveOutcome saveDerivedKeywords(boolean important, LinkedHashSet<String> derivedKeywords) {
        try {
            Bundle config = getContentResolver().call(
                    HyperSettingsUi.PROVIDER, "get_config", null, null);
            if (config == null) return SaveOutcome.failure("读取现有规则失败，请重试");

            String ruleKey = important
                    ? Config.KEY_RULES_GLOBAL_IMPORTANT : Config.KEY_RULES_GLOBAL_NOISE;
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
            if (mDestroyed) return;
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

    /** 统一按行 trim、去空行并去重，兼容已有规则及 AI 返回的带换行关键词。 */
    private static void addKeywordLines(Set<String> target, String raw) {
        if (raw == null || raw.isEmpty()) return;
        for (String line : raw.split("\\r?\\n|\\r")) {
            String keyword = line.trim();
            if (!keyword.isEmpty()) target.add(keyword);
        }
    }

    private String resolveAppLabel(String packageName, String fallback) {
        try {
            CharSequence label = getPackageManager().getApplicationLabel(
                    getPackageManager().getApplicationInfo(packageName, 0));
            if (label != null && label.length() > 0) return label.toString();
        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
        }
        return fallback;
    }

    private static String formatTimestamp(long timestamp) {
        if (timestamp <= 0) return "";
        return DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                .format(new Date(timestamp));
    }

    private static Thread daemonThread(Runnable runnable, String name) {
        Thread thread = new Thread(runnable, name);
        thread.setDaemon(true);
        return thread;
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

        NotificationItem(String packageName, String appLabel, String title, String text, long timestamp) {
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

    private static final class SaveOutcome {
        final boolean success;
        final LinkedHashSet<String> mergedKeywords;
        final String errorMessage;

        private SaveOutcome(boolean success, LinkedHashSet<String> mergedKeywords, String errorMessage) {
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
