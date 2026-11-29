package dev.vivitune.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Typeface;
import android.net.VpnService;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;
import java.text.Collator;
import java.util.*;

public final class MainActivity extends Activity implements SharedPreferences.OnSharedPreferenceChangeListener {
    private static final int VPN_REQUEST = 1;
    private SharedPreferences prefs;
    private EditText link;
    private RadioButton all, selected;
    private Button apps, connect;
    private TextView status;
    private Set<String> packages;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("vpn", MODE_PRIVATE);
        packages = new HashSet<>(prefs.getStringSet("packages", Collections.emptySet()));
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN |
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);

        ScrollView screen = new ScrollView(this);
        screen.setFitsSystemWindows(true);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int inset = Math.round(20 * getResources().getDisplayMetrics().density);
        body.setPadding(inset, inset, inset, inset);
        body.setFocusableInTouchMode(true);
        screen.addView(body);
        setContentView(screen);

        TextView title = new TextView(this);
        title.setText("ViviTune");
        title.setTextSize(30);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        body.addView(title);
        status = new TextView(this);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setPadding(0, 0, 0, inset);
        body.addView(status);

        TextView label = new TextView(this);
        label.setText("Ссылка VLESS");
        body.addView(label);
        link = new EditText(this);
        link.setId(View.generateViewId());
        label.setLabelFor(link.getId());
        link.setSingleLine(true);
        link.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        link.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        link.setSaveEnabled(false);
        link.setHint("vless://…");
        link.setText(prefs.getString("link", ""));
        body.addView(link);

        RadioGroup modes = new RadioGroup(this);
        modes.setPadding(0, inset, 0, 0);
        all = new RadioButton(this);
        all.setId(View.generateViewId());
        all.setText("Все приложения");
        selected = new RadioButton(this);
        selected.setId(View.generateViewId());
        selected.setText("Только выбранные приложения");
        modes.addView(all);
        modes.addView(selected);
        modes.check(prefs.getBoolean("selected", false) ? selected.getId() : all.getId());
        body.addView(modes);
        apps = new Button(this);
        apps.setOnClickListener(v -> chooseApps());
        body.addView(apps);
        modes.setOnCheckedChangeListener((group, id) -> {
            prefs.edit().putBoolean("selected", selected.isChecked()).apply();
            refreshApps();
        });
        refreshApps();

        connect = new Button(this);
        body.addView(connect);
        connect.setOnClickListener(v -> {
            if (TunnelService.isRunning()) {
                startService(new Intent(this, TunnelService.class).setAction("dev.vivitune.android.STOP"));
            } else {
                connect();
            }
        });
    }

    private void refreshApps() {
        apps.setVisibility(selected.isChecked() ? View.VISIBLE : View.GONE);
        apps.setText("Выбрать приложения (" + packages.size() + ")");
    }

    private void chooseApps() {
        PackageManager pm = getPackageManager();
        Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        Map<String, String> labels = new HashMap<>();
        for (ResolveInfo result : pm.queryIntentActivities(intent, 0)) {
            String name = result.activityInfo.packageName;
            if (!name.equals(getPackageName())) {
                labels.put(name, result.activityInfo.applicationInfo.loadLabel(pm).toString());
            }
        }
        List<String> names = new ArrayList<>(labels.keySet());
        Collator collator = Collator.getInstance();
        Collections.sort(names, (a, b) -> {
            int byLabel = collator.compare(labels.get(a), labels.get(b));
            return byLabel != 0 ? byLabel : a.compareTo(b);
        });
        String[] rows = new String[names.size()];
        boolean[] checked = new boolean[names.size()];
        Set<String> draft = new HashSet<>(packages);
        draft.retainAll(names);
        for (int i = 0; i < names.size(); i++) {
            String name = names.get(i);
            rows[i] = labels.get(name) + "\n" + name;
            checked[i] = draft.contains(name);
        }
        new AlertDialog.Builder(this).setTitle("Приложения через VPN")
                .setMultiChoiceItems(rows, checked, (dialog, i, enabled) -> {
                    if (enabled) draft.add(names.get(i));
                    else draft.remove(names.get(i));
                })
                .setPositiveButton("Сохранить", (dialog, which) -> {
                    packages = draft;
                    prefs.edit().putStringSet("packages", new HashSet<>(packages)).apply();
                    refreshApps();
                }).setNegativeButton("Отмена", null).show();
    }

    private void connect() {
        String value = link.getText().toString().trim();
        if (!value.startsWith("vless://") || value.length() == 8) {
            link.setError("Вставьте ссылку, начинающуюся с vless://");
            link.requestFocus();
            return;
        }
        if (selected.isChecked() && packages.isEmpty()) {
            Toast.makeText(this, "Выберите хотя бы одно приложение", Toast.LENGTH_SHORT).show();
            chooseApps();
            return;
        }
        prefs.edit().putString("link", value).apply();
        Intent permission = VpnService.prepare(this);
        if (permission == null) startTunnel();
        else startActivityForResult(permission, VPN_REQUEST);
    }

    private void startTunnel() {
        startForegroundService(new Intent(this, TunnelService.class).setAction("dev.vivitune.android.START"));
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != VPN_REQUEST) return;
        if (result == RESULT_OK) startTunnel();
        else Toast.makeText(this, "Разрешение на VPN не получено", Toast.LENGTH_SHORT).show();
    }

    @Override protected void onStart() {
        super.onStart();
        prefs.registerOnSharedPreferenceChangeListener(this);
        refreshStatus();
    }

    @Override protected void onPause() {
        prefs.edit().putString("link", link.getText().toString().trim()).apply();
        super.onPause();
    }

    @Override protected void onStop() {
        prefs.unregisterOnSharedPreferenceChangeListener(this);
        super.onStop();
    }

    @Override public void onSharedPreferenceChanged(SharedPreferences ignored, String key) {
        if ("status".equals(key)) refreshStatus();
    }

    private void refreshStatus() {
        String message = prefs.getString("status", "Отключено");
        boolean active = TunnelService.isRunning();
        if (!active && ("Подключено".equals(message) || "Подключение…".equals(message)
                || "Отключение…".equals(message))) message = "Отключено";
        status.setText(message);
        link.setEnabled(!active);
        all.setEnabled(!active);
        selected.setEnabled(!active);
        apps.setEnabled(!active);
        connect.setText(active ? "Отключить" : "Подключить");
    }
}
