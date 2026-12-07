package io.github.internetbugs.localainotif;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 指定应用的通知关键词规则编辑页。
 *
 * <p>通过 Intent extra "packageName" 传入目标应用包名。顶部展示应用名，
 * 下方两个多行输入框分别维护「重要通知关键词」与「不重要通知关键词」，
 * 每行一个关键词。保存后按行整理成换行拼接字符串，经 provider 配置通道写入，
 * key 使用 {@link Config#KEY_RULES_IMPORTANT_PREFIX} / {@link Config#KEY_RULES_NOISE_PREFIX}
 * 前缀加包名，供规则覆盖引擎（system_server 侧）读取。</p>
 */
public final class AppRulesActivity extends Activity {
    /** Intent extra key：目标应用包名。 */
    public static final String EXTRA_PACKAGE_NAME = "packageName";

    private HyperSettingsUi.Palette mPalette;
    private String mPackageName;
    private EditText mImportantEdit;
    private EditText mNoiseEdit;
    private TextView mSaveButton;

    private boolean mSaving;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        boolean isDark = HyperSettingsUi.applyTheme(this);
        super.onCreate(savedInstanceState);

        mPackageName = resolvePackageName();
        mPalette = HyperSettingsUi.Palette.of(isDark);
        HyperSettingsUi.configureEdgeToEdge(this, mPalette);

        setContentView(buildContentView());
        loadRules();
    }

    private String resolvePackageName() {
        Intent intent = getIntent();
        if (intent != null && intent.hasExtra(EXTRA_PACKAGE_NAME)) {
            String pkg = intent.getStringExtra(EXTRA_PACKAGE_NAME);
            if (pkg != null && !pkg.isEmpty()) return pkg;
        }
        return "";
    }

    private String resolveAppLabel() {
        if (mPackageName.isEmpty()) return "全部应用";
        try {
            PackageManager pm = getPackageManager();
            CharSequence label = pm.getApplicationLabel(pm.getApplicationInfo(mPackageName, 0));
            return label != null && label.length() > 0 ? label.toString() : mPackageName;
        } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {
            return mPackageName;
        }
    }

    private View buildContentView() {
        HyperSettingsUi.PageShell shell = HyperSettingsUi.buildPageShell(
                this, mPalette, mPackageName.isEmpty() ? "关键词规则" : "应用规则", true);
        LinearLayout content = shell.content;

        // 应用名卡片
        content.addView(HyperSettingsUi.createSmallTitle(
                this, mPalette, mPackageName.isEmpty() ? "范围" : "应用", 4));
        LinearLayout appCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        TextView appName = new TextView(this);
        appName.setText(resolveAppLabel());
        appName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        appName.setTypeface(HyperSettingsUi.typeface(500));
        appName.setTextColor(mPalette.textPrimary);
        appName.setIncludeFontPadding(false);
        LinearLayout.LayoutParams appNameLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        appNameLp.setMargins(HyperSettingsUi.dp(this, 16), HyperSettingsUi.dp(this, 14),
                HyperSettingsUi.dp(this, 16), HyperSettingsUi.dp(this, 14));
        appName.setLayoutParams(appNameLp);
        appCard.addView(appName);

        TextView appPackage = new TextView(this);
        appPackage.setText(mPackageName.isEmpty() ? "对全部应用的通知生效" : mPackageName);
        appPackage.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        appPackage.setTypeface(HyperSettingsUi.typeface(400));
        appPackage.setTextColor(mPalette.textTertiary);
        appPackage.setIncludeFontPadding(false);
        LinearLayout.LayoutParams appPackageLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        appPackageLp.setMargins(HyperSettingsUi.dp(this, 16), 0,
                HyperSettingsUi.dp(this, 16), HyperSettingsUi.dp(this, 14));
        appPackage.setLayoutParams(appPackageLp);
        appCard.addView(appPackage);
        content.addView(appCard);

        // 重要通知关键词
        content.addView(HyperSettingsUi.createSmallTitle(this, mPalette, "重要通知关键词", 18));
        LinearLayout importantCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        mImportantEdit = createKeywordEditor("每行一个关键词");
        importantCard.addView(mImportantEdit);
        content.addView(importantCard);

        // 不重要通知关键词
        content.addView(HyperSettingsUi.createSmallTitle(this, mPalette, "不重要通知关键词", 18));
        LinearLayout noiseCard = HyperSettingsUi.createGroupCard(this, mPalette, 0);
        mNoiseEdit = createKeywordEditor("每行一个关键词");
        noiseCard.addView(mNoiseEdit);
        content.addView(noiseCard);

        // 保存按钮
        mSaveButton = HyperSettingsUi.createCapsuleButton(
                this, mPalette, "保存", HyperSettingsUi.CapsuleStyle.PRIMARY_BLUE);
        mSaveButton.setMinWidth(ViewGroup.LayoutParams.MATCH_PARENT);
        mSaveButton.setMinimumHeight(HyperSettingsUi.dp(this, 48));
        mSaveButton.setOnClickListener(v -> onSaveClicked());
        LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, HyperSettingsUi.dp(this, 48));
        saveLp.setMargins(HyperSettingsUi.dp(this, 12), HyperSettingsUi.dp(this, 20),
                HyperSettingsUi.dp(this, 12), 0);
        mSaveButton.setLayoutParams(saveLp);
        content.addView(mSaveButton);

        content.addView(HyperSettingsUi.createFooter(
                this,
                mPalette,
                "命中任一关键词后，重要通知会置顶、不重要通知会收进折叠。"));

        return shell.root;
    }

    private EditText createKeywordEditor(String hint) {
        EditText editor = new EditText(this);
        editor.setHint(hint);
        editor.setGravity(Gravity.TOP | Gravity.START);
        editor.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        editor.setTypeface(Typeface.MONOSPACE);
        editor.setTextColor(mPalette.textPrimary);
        editor.setHintTextColor(mPalette.textTertiary);
        editor.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        editor.setMinLines(5);
        editor.setGravity(Gravity.TOP | Gravity.START);
        editor.setPadding(HyperSettingsUi.dp(this, 16), HyperSettingsUi.dp(this, 12),
                HyperSettingsUi.dp(this, 16), HyperSettingsUi.dp(this, 12));
        editor.setBackground(null);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        editor.setLayoutParams(lp);
        return editor;
    }

    private void loadRules() {
        new Thread(() -> {
            Bundle result = null;
            try {
                result = getContentResolver().call(
                        HyperSettingsUi.PROVIDER, "get_config", null, null);
            } catch (RuntimeException ignored) {
            }
            Bundle finalResult = result;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || finalResult == null) return;
                String important = finalResult.getString(importantKey(), "");
                String noise = finalResult.getString(noiseKey(), "");
                if (mImportantEdit != null) mImportantEdit.setText(important);
                if (mNoiseEdit != null) mNoiseEdit.setText(noise);
            });
        }, "LocalAiNotif-rules-load").start();
    }

    private void onSaveClicked() {
        if (mSaving) return;
        String important = normalizeKeywords(mImportantEdit.getText().toString());
        String noise = normalizeKeywords(mNoiseEdit.getText().toString());
        mSaving = true;
        mSaveButton.setEnabled(false);

        Bundle delta = new Bundle();
        delta.putString(importantKey(), important);
        delta.putString(noiseKey(), noise);

        HyperSettingsUi.saveConfigAsync(
                this, null, "LocalAiNotif-rules-save", delta,
                result -> {
                    Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show();
                    finish();
                },
                () -> {
                    Toast.makeText(this, "保存失败，请重试", Toast.LENGTH_SHORT).show();
                },
                "无法保存规则");
    }

    private String importantKey() {
        return mPackageName.isEmpty()
                ? Config.KEY_RULES_GLOBAL_IMPORTANT
                : Config.KEY_RULES_IMPORTANT_PREFIX + mPackageName;
    }

    private String noiseKey() {
        return mPackageName.isEmpty()
                ? Config.KEY_RULES_GLOBAL_NOISE
                : Config.KEY_RULES_NOISE_PREFIX + mPackageName;
    }

    /** 按行整理：逐行 trim、去空行，以 "\n" 拼接（与规则覆盖引擎 split("\\r?\\n") 对齐）。 */
    private static String normalizeKeywords(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        String[] lines = raw.split("\\r?\\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(trimmed);
        }
        return sb.toString();
    }
}
