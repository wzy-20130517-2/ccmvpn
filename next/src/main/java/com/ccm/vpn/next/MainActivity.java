package com.ccm.vpn.next;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.VpnService;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.graphics.drawable.GradientDrawable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public final class MainActivity extends Activity {
    private static final int BG = Color.rgb(11, 16, 32);
    private static final int SURFACE = Color.rgb(20, 27, 47);
    private static final int SURFACE_2 = Color.rgb(28, 39, 64);
    private static final int BLUE = Color.rgb(110, 168, 254);
    private static final int GREEN = Color.rgb(77, 212, 165);
    private static final int TEXT = Color.rgb(244, 247, 255);
    private static final int MUTED = Color.rgb(155, 168, 199);
    private static final int RED = Color.rgb(255, 124, 138);
    private static volatile MainActivity current;
    private ProxySettings settings;
    private TextView status, speed, statusDot, modeHint;
    private EditText host, localPort;
    private RadioButton global, apps, port;
    private RadioGroup modeGroup;
    private ListView appList;
    private final List<ApplicationInfo> launchable = new ArrayList<>();
    private final List<String> selected = new ArrayList<>();
    private Button connect;

    public static void emitState(String text) {
        MainActivity activity = current;
        if (activity != null) activity.runOnUiThread(() -> {
            activity.status.setText(text);
            boolean connected = text.contains("已连接");
            activity.statusDot.setTextColor(connected ? GREEN : text.contains("失败") ? RED : BLUE);
        });
    }
    public static void emitStats(String text) {
        MainActivity activity = current;
        if (activity != null) activity.runOnUiThread(() -> activity.speed.setText(text));
    }
    public static void emitError(String text) { emitState(text); }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        current = this;
        settings = new ProxySettings(this);
        buildUi();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BG);
        LinearLayout root = column(20);
        root.setPadding(dp(20), dp(26), dp(20), dp(26));
        scroll.addView(root);

        LinearLayout header = row(0);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout heading = column(2);
        TextView eyebrow = label("SECURE NETWORK", 11, BLUE);
        eyebrow.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        heading.addView(eyebrow);
        TextView title = label("CCMVPN", 30, TEXT);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        heading.addView(title);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        TextView badge = label("NEXT", 12, BG);
        badge.setGravity(Gravity.CENTER);
        badge.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        badge.setBackground(round(BLUE, 14));
        header.addView(badge, new LinearLayout.LayoutParams(dp(58), dp(32)));
        root.addView(header);

        LinearLayout statusCard = card();
        LinearLayout statusRow = row(10);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        statusDot = label("●", 20, BLUE);
        statusRow.addView(statusDot, new LinearLayout.LayoutParams(dp(30), -2));
        LinearLayout statusText = column(2);
        status = label("未连接", 17, TEXT);
        status.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        speed = label("↑ 0.00 MB/s    ↓ 0.00 MB/s", 13, MUTED);
        statusText.addView(status);
        statusText.addView(speed);
        statusRow.addView(statusText, new LinearLayout.LayoutParams(0, -2, 1));
        TextView link = label("● READY", 11, GREEN);
        link.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        statusRow.addView(link);
        statusCard.addView(statusRow);
        root.addView(statusCard);

        root.addView(sectionTitle("连接模式"));
        modeGroup = new RadioGroup(this);
        modeGroup.setOrientation(RadioGroup.HORIZONTAL);
        modeGroup.setPadding(dp(4), dp(4), dp(4), dp(4));
        modeGroup.setBackground(round(SURFACE, 18));
        global = mode("全局", "整机流量", true);
        apps = mode("应用", "按应用", false);
        port = mode("端口", "SOCKS5", false);
        modeGroup.addView(global, new RadioGroup.LayoutParams(0, dp(60), 1));
        modeGroup.addView(apps, new RadioGroup.LayoutParams(0, dp(60), 1));
        modeGroup.addView(port, new RadioGroup.LayoutParams(0, dp(60), 1));
        root.addView(modeGroup);
        modeHint = label("所有 IPv4 流量通过隧道转发", 12, MUTED);
        modeHint.setPadding(dp(4), dp(7), 0, 0);
        root.addView(modeHint);

        root.addView(sectionTitle("节点设置"));
        LinearLayout endpoint = card();
        endpoint.addView(fieldLabel("ACCESS HOSTNAME"));
        host = field(settings.host(), false);
        endpoint.addView(host, new LinearLayout.LayoutParams(-1, dp(48)));
        LinearLayout portRow = row(12);
        LinearLayout localBox = column(4);
        localBox.addView(fieldLabel("本地隧道端口"));
        localPort = field(String.valueOf(settings.localPort()), true);
        localBox.addView(localPort, new LinearLayout.LayoutParams(-1, dp(48)));
        portRow.addView(localBox, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout protocolBox = column(4);
        protocolBox.addView(fieldLabel("传输协议"));
        TextView protocol = label("Cloudflare TCP", 14, TEXT);
        protocol.setGravity(Gravity.CENTER_VERTICAL);
        protocol.setPadding(dp(14), 0, 0, 0);
        protocol.setBackground(round(SURFACE_2, 12));
        protocolBox.addView(protocol, new LinearLayout.LayoutParams(-1, dp(48)));
        portRow.addView(protocolBox, new LinearLayout.LayoutParams(0, -2, 1));
        endpoint.addView(portRow);
        root.addView(endpoint);

        root.addView(sectionTitle("分应用选择"));
        appList = new ListView(this);
        appList.setChoiceMode(ListView.CHOICE_MODE_MULTIPLE);
        appList.setDivider(null);
        appList.setBackground(round(SURFACE, 16));
        loadApps();
        appList.setVisibility(View.GONE);
        root.addView(appList, new LinearLayout.LayoutParams(-1, dp(230)));

        connect = actionButton("连接 CCMVPN", BLUE);
        connect.setOnClickListener(v -> requestVpn());
        root.addView(connect, new LinearLayout.LayoutParams(-1, dp(54)));
        Button disconnect = actionButton("断开连接", SURFACE_2);
        disconnect.setTextColor(MUTED);
        disconnect.setOnClickListener(v -> stopVpn());
        root.addView(disconnect, new LinearLayout.LayoutParams(-1, dp(48)));

        TextView footer = label("端到端速度取决于节点位置与线路质量", 11, MUTED);
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(0, dp(8), 0, 0);
        root.addView(footer);
        modeGroup.setOnCheckedChangeListener((group, checkedId) -> updateModeUi());
        setContentView(scroll);
    }

    private void updateModeUi() {
        if (apps.isChecked()) {
            appList.setVisibility(View.VISIBLE);
            modeHint.setText("只让选中的应用进入 VPN");
        } else if (port.isChecked()) {
            appList.setVisibility(View.GONE);
            modeHint.setText("监听 127.0.0.1 端口，提供 SOCKS5 代理");
        } else {
            appList.setVisibility(View.GONE);
            modeHint.setText("所有 IPv4 流量通过隧道转发");
        }
    }

    private void requestVpn() {
        Mode mode = selectedMode();
        int portNumber = number(localPort, 1081);
        settings.save(host.getText().toString().trim(), portNumber, mode, selectedPackages());
        if (mode == Mode.PORT) { startVpn(null); return; }
        Intent permission = VpnService.prepare(this);
        if (permission != null) startActivityForResult(permission, 42); else startVpn(mode);
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == 42 && result == RESULT_OK) startVpn(selectedMode());
    }
    private void startVpn(Mode mode) {
        connect.setText("连接中…");
        Intent intent = new Intent(this, CcmVpnService.class).setAction(CcmVpnService.ACTION_START)
                .putExtra(CcmVpnService.EXTRA_MODE, (mode == null ? Mode.PORT : mode).name())
                .putExtra(CcmVpnService.EXTRA_HOST, host.getText().toString().trim())
                .putExtra(CcmVpnService.EXTRA_LOCAL_PORT, number(localPort, 1081))
                .putExtra(CcmVpnService.EXTRA_APPS, selectedPackages());
        if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(intent); else startService(intent);
    }
    private void stopVpn() {
        connect.setText("连接 CCMVPN");
        startService(new Intent(this, CcmVpnService.class).setAction(CcmVpnService.ACTION_STOP));
    }

    private void loadApps() {
        String saved = settings.apps();
        if (!saved.isBlank()) selected.addAll(java.util.Arrays.asList(saved.split("\\n")));
        Intent query = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (android.content.pm.ResolveInfo info : getPackageManager().queryIntentActivities(query, 0)) {
            if (info.activityInfo != null && launchable.stream().noneMatch(a -> a.packageName.equals(info.activityInfo.packageName))) launchable.add(info.activityInfo.applicationInfo);
        }
        launchable.sort(Comparator.comparing(a -> String.valueOf(getPackageManager().getApplicationLabel(a))));
        String[] names = new String[launchable.size()];
        for (int i = 0; i < names.length; i++) names[i] = getPackageManager().getApplicationLabel(launchable.get(i)) + "\n" + launchable.get(i).packageName;
        appList.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_list_item_multiple_choice, names) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                TextView view = (TextView) super.getView(position, convertView, parent);
                view.setTextColor(TEXT); view.setTextSize(13); view.setPadding(dp(16), dp(8), dp(8), dp(8)); view.setBackgroundColor(SURFACE);
                return view;
            }
        });
        for (int i = 0; i < launchable.size(); i++) appList.setItemChecked(i, selected.contains(launchable.get(i).packageName));
        appList.setOnItemClickListener((parent, view, position, id) -> {
            String pkg = launchable.get(position).packageName;
            if (appList.isItemChecked(position)) { if (!selected.contains(pkg)) selected.add(pkg); } else selected.remove(pkg);
        });
    }
    private String selectedPackages() { return String.join("\n", selected); }
    private Mode selectedMode() { return global.isChecked() ? Mode.GLOBAL : apps.isChecked() ? Mode.APPS : Mode.PORT; }

    private RadioButton mode(String title, String subtitle, boolean checked) {
        RadioButton radio = new RadioButton(this);
        radio.setId(View.generateViewId()); radio.setText(title + "\n" + subtitle); radio.setTextSize(13); radio.setTextColor(TEXT); radio.setGravity(Gravity.CENTER); radio.setButtonTintList(new android.content.res.ColorStateList(new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}}, new int[]{BLUE, MUTED})); radio.setChecked(checked); return radio;
    }
    private EditText field(String value, boolean numeric) {
        EditText edit = new EditText(this); edit.setText(value); edit.setSingleLine(); edit.setTextColor(TEXT); edit.setHintTextColor(MUTED); edit.setTextSize(14); edit.setPadding(dp(14), 0, dp(10), 0); edit.setBackground(round(SURFACE_2, 12));
        if (numeric) edit.setInputType(InputType.TYPE_CLASS_NUMBER); return edit;
    }
    private TextView fieldLabel(String value) { TextView text = label(value, 10, MUTED); text.setTypeface(Typeface.DEFAULT, Typeface.BOLD); text.setPadding(dp(4), dp(2), 0, dp(6)); return text; }
    private TextView sectionTitle(String value) { TextView text = label(value, 13, TEXT); text.setTypeface(Typeface.DEFAULT, Typeface.BOLD); text.setPadding(dp(2), dp(8), 0, dp(0)); return text; }
    private Button actionButton(String value, int color) { Button button = new Button(this); button.setText(value); button.setTextSize(15); button.setTextColor(TEXT); button.setAllCaps(false); button.setTypeface(Typeface.DEFAULT, Typeface.BOLD); button.setBackground(round(color, 16)); return button; }
    private TextView label(String value, float size, int color) { TextView text = new TextView(this); text.setText(value); text.setTextSize(size); text.setTextColor(color); return text; }
    private LinearLayout row(int gap) { LinearLayout layout = new LinearLayout(this); layout.setOrientation(LinearLayout.HORIZONTAL); layout.setPadding(0, gap / 2, 0, gap / 2); return layout; }
    private LinearLayout column(int gap) { LinearLayout layout = new LinearLayout(this); layout.setOrientation(LinearLayout.VERTICAL); layout.setPadding(0, gap / 2, 0, gap / 2); return layout; }
    private LinearLayout card() { LinearLayout layout = column(12); layout.setPadding(dp(16), dp(14), dp(16), dp(14)); layout.setBackground(round(SURFACE, 18)); return layout; }
    private GradientDrawable round(int color, int radius) { GradientDrawable drawable = new GradientDrawable(); drawable.setColor(color); drawable.setCornerRadius(dp(radius)); return drawable; }
    private int number(EditText edit, int fallback) { try { return Integer.parseInt(edit.getText().toString()); } catch (Exception ignored) { return fallback; } }
    private int dp(int value) { return (int) (value * getResources().getDisplayMetrics().density + 0.5f); }
    @Override protected void onDestroy() { if (current == this) current = null; super.onDestroy(); }
}
