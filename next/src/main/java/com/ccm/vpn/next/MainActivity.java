package com.ccm.vpn.next;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.VpnService;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class MainActivity extends Activity {
    enum State { IDLE, STARTING, ONLINE, FAILED }
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final int REQUEST_NOTIFICATIONS = 43;
    private static MainActivity current;
    private static State state = State.IDLE;
    private static String detail = "";
    private static String rates = "↑  —      ↓  —";
    private ProxySettings settings;
    private Mode mode;
    private String host;
    private int port;
    private final Set<String> selected = new HashSet<>();
    private final TextView[] tabs = new TextView[Mode.values().length];
    private TextView status, subtitle, speed, hint, endpoint, picker;
    private Power power;
    private int bg, surface, raised, blue, green, text, muted, red;

    static void emitState(State next, String message) {
        MAIN.post(() -> {
            state = next;
            detail = message == null ? "无法启动前台服务" : message;
            if (next != State.ONLINE) rates = "↑  —      ↓  —";
            if (current != null) current.render();
        });
    }

    static void emitError(String message) { emitState(State.FAILED, message); }

    static void emitStats(String value) {
        MAIN.post(() -> {
            if (state != State.ONLINE) return;
            rates = value;
            if (current != null) current.speed.setText(value);
        });
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        bg = getColor(R.color.ccm_bg);
        surface = getColor(R.color.ccm_surface);
        raised = getColor(R.color.ccm_surface_2);
        blue = getColor(R.color.ccm_blue);
        green = getColor(R.color.ccm_green);
        red = getColor(R.color.ccm_red);
        text = getColor(R.color.ccm_text);
        muted = getColor(R.color.ccm_muted);
        settings = new ProxySettings(this);
        host = settings.host();
        port = settings.localPort();
        mode = settings.mode();
        selected.addAll(Arrays.asList(settings.apps().split("\n")));
        selected.remove("");
        selected.remove(getPackageName());
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(bg);
        scroll.setFillViewport(true);
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            }
            return insets;
        });
        LinearLayout root = layout(false);
        root.setPadding(dp(22), dp(16), dp(22), dp(24));
        scroll.addView(root);
        LinearLayout top = layout(true);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.mipmap.ic_launcher);
        top.addView(logo, dp(38), dp(38));
        TextView title = label("CCMVPN", 20, text, true);
        title.setPadding(dp(10), 0, 0, 0);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        TextView badge = label("NEXT", 11, blue, true);
        badge.setLetterSpacing(0.12f);
        top.addView(badge);
        add(root, top, 0);
        LinearLayout hero = layout(false);
        hero.setGravity(Gravity.CENTER);
        hero.setPadding(0, dp(22), 0, dp(24));
        power = new Power();
        power.setOnClickListener(v -> {
            if (state == State.STARTING || state == State.ONLINE) {
                startService(new Intent(this, CcmVpnService.class).setAction(CcmVpnService.ACTION_STOP));
            } else requestVpn();
        });
        hero.addView(power, dp(180), dp(180));
        status = centered("", 23, text, true);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(hero, status, 8);
        subtitle = centered("", 13, muted, false);
        subtitle.setTextIsSelectable(true);
        add(hero, subtitle, 5);
        speed = centered("", 14, text, false);
        speed.setTypeface(Typeface.MONOSPACE);
        add(hero, speed, 18);
        root.addView(hero, new LinearLayout.LayoutParams(-1, -2, 1));
        add(root, label("代理模式", 13, muted, true), 6);
        LinearLayout modes = layout(true);
        modes.setBackground(round(surface, 18));
        modes.setPadding(dp(4), dp(4), dp(4), dp(4));
        for (Mode m : Mode.values()) {
            TextView tab = centered(m == Mode.APPS ? "分应用" : m.title, 14, text, true);
            tabs[m.ordinal()] = tab;
            tab.setMinHeight(dp(46));
            tab.setOnClickListener(v -> { mode = m; save(); render(); });
            modes.addView(tab, new LinearLayout.LayoutParams(0, -2, 1));
        }
        add(root, modes, 10);
        hint = label("", 12, muted, false);
        add(root, hint, 9);
        picker = card("代理应用");
        picker.setOnClickListener(v -> chooseApps());
        add(root, picker, 12);
        endpoint = card("节点设置");
        endpoint.setOnClickListener(v -> editServer());
        add(root, endpoint, 12);
        setContentView(scroll);
        render();
    }

    @Override protected void onStart() { super.onStart(); current = this; render(); }
    @Override protected void onStop() { if (current == this) current = null; super.onStop(); }

    private void render() {
        boolean online = state == State.ONLINE;
        boolean busy = online || state == State.STARTING;
        int accent = online ? green : state == State.FAILED ? red : blue;
        power.tint = accent;
        power.invalidate();
        String action = online ? "断开连接" : busy ? "取消连接" : state == State.FAILED ? "重新连接" : "连接";
        power.setContentDescription(action);
        status.setText(online ? "已连接" : busy ? "正在连接" : state == State.FAILED ? "连接失败" : "未连接");
        status.setTextColor(online || state == State.FAILED ? accent : text);
        subtitle.setText(detail.isEmpty() ? "轻触电源键" + action : detail);
        speed.setText(rates);
        speed.setTextColor(online ? text : muted);
        for (Mode m : Mode.values()) {
            TextView tab = tabs[m.ordinal()];
            tab.setSelected(mode == m);
            tab.setEnabled(!busy);
            tab.setTextColor(mode == m ? bg : muted);
            tab.setBackground(round(mode == m ? blue : surface, 14));
        }
        hint.setText(mode == Mode.PORT ? "SOCKS5  ·  127.0.0.1:" + port + "，不接管系统流量" :
                mode == Mode.APPS ? "仅代理选中的应用" : "代理本机 IPv4 流量，不含 CCMVPN 自身");
        picker.setVisibility(mode == Mode.APPS ? View.VISIBLE : View.GONE);
        picker.setText("代理应用    ·    已选 " + selected.size() + " 个");
        endpoint.setText("节点设置\n" + host + "  ·  " + port);
        picker.setEnabled(!busy);
        endpoint.setEnabled(!busy);
        for (TextView row : new TextView[]{picker, endpoint}) {
            row.setAlpha(busy ? .68f : 1f);
            row.setCompoundDrawablesWithIntrinsicBounds(0, 0, busy ? 0 : R.drawable.ic_next, 0);
        }
    }

    private void editServer() {
        LinearLayout form = layout(false);
        form.setPadding(dp(22), dp(8), dp(22), 0);
        EditText name = field(host, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        EditText number = field(String.valueOf(port), InputType.TYPE_CLASS_NUMBER);
        add(form, label("Cloudflare 主机名", 13, muted, false), 8);
        add(form, name, 4);
        add(form, label("本地端口", 13, muted, false), 14);
        add(form, number, 4);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("节点设置").setView(form)
                .setNegativeButton("取消", null).setPositiveButton("保存", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String value = name.getText().toString().trim();
            if (!value.matches("[A-Za-z0-9.-]+")) { name.setError("只填主机名，不含协议或路径"); return; }
            int n;
            try { n = Integer.parseInt(number.getText().toString()); }
            catch (NumberFormatException e) { n = 0; }
            if (n < 1024 || n > 65534) { number.setError("端口范围为 1024–65534"); return; }
            host = value; port = n;
            save(); render(); dialog.dismiss();
        });
    }

    private void chooseApps() {
        Map<String, String> names = new LinkedHashMap<>();
        Intent query = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo info : getPackageManager().queryIntentActivities(query, 0)) {
            String pkg = info.activityInfo.packageName;
            if (!pkg.equals(getPackageName())) names.put(pkg, info.loadLabel(getPackageManager()).toString());
        }
        List<String> keys = new ArrayList<>(names.keySet());
        keys.sort(Comparator.comparing(names::get));
        String[] items = new String[keys.size()];
        boolean[] checked = new boolean[items.length];
        for (int i = 0; i < items.length; i++) {
            String key = keys.get(i);
            items[i] = names.get(key) + "\n" + key;
            checked[i] = selected.contains(key);
        }
        new AlertDialog.Builder(this).setTitle("选择代理应用")
                .setMultiChoiceItems(items, checked, (d, i, value) -> checked[i] = value)
                .setNegativeButton("取消", null).setPositiveButton("完成", (d, which) -> {
                    selected.clear();
                    for (int i = 0; i < checked.length; i++) if (checked[i]) selected.add(keys.get(i));
                    save(); render();
                }).show();
    }

    private void save() { settings.save(host, port, mode, String.join("\n", selected)); }
    private void requestVpn() {
        if (mode == Mode.APPS && selected.isEmpty()) { chooseApps(); return; }
        if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
                && !getPreferences(MODE_PRIVATE).getBoolean("asked_notifications", false)) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, REQUEST_NOTIFICATIONS);
            return;
        }
        prepareVpn();
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request != REQUEST_NOTIFICATIONS) return;
        if (results.length > 0) getPreferences(MODE_PRIVATE).edit().putBoolean("asked_notifications", true).apply();
        prepareVpn();
    }

    private void prepareVpn() {
        Intent grant = mode == Mode.PORT ? null : VpnService.prepare(this);
        if (grant == null) startVpn(); else startActivityForResult(grant, 42);
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != 42) return;
        if (result == RESULT_OK) startVpn(); else emitState(State.IDLE, "未获得系统 VPN 授权");
    }
    private void startVpn() {
        state = State.STARTING;
        detail = "正在验证节点，轻触可取消";
        render();
        Intent intent = new Intent(this, CcmVpnService.class).setAction(CcmVpnService.ACTION_START)
                .putExtra(CcmVpnService.EXTRA_MODE, mode.name()).putExtra(CcmVpnService.EXTRA_HOST, host)
                .putExtra(CcmVpnService.EXTRA_LOCAL_PORT, port).putExtra(CcmVpnService.EXTRA_APPS, String.join("\n", selected));
        try { startForegroundService(intent); }
        catch (RuntimeException e) { emitError(e.getMessage()); }
    }

    private final class Power extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        int tint;
        Power() { super(MainActivity.this); setFocusable(true); }
        @Override public CharSequence getAccessibilityClassName() { return "android.widget.Button"; }
        @Override protected void drawableStateChanged() { super.drawableStateChanged(); invalidate(); }
        @Override protected void onDraw(Canvas canvas) {
            float r = Math.min(getWidth(), getHeight()) * .5f;
            canvas.translate(getWidth() / 2f, getHeight() / 2f);
            canvas.scale(r / 90, r / 90);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(tint); paint.setAlpha(16); canvas.drawCircle(0, 0, 90, paint);
            paint.setAlpha(34); canvas.drawCircle(0, 0, 78, paint);
            paint.setAlpha(isPressed() ? 175 : 255); canvas.drawCircle(0, 0, 65, paint);
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(5); paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(bg); canvas.drawArc(-24, -23, 24, 25, -52, 284, false, paint);
            canvas.drawLine(0, -28, 0, -3, paint);
        }
    }
    private LinearLayout layout(boolean horizontal) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(horizontal ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        if (horizontal) box.setGravity(Gravity.CENTER_VERTICAL);
        return box;
    }
    private void add(LinearLayout box, View child, int margin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(margin);
        box.addView(child, params);
    }
    private TextView label(String value, int size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(value); t.setTextSize(size); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }
    private TextView centered(String value, int size, int color, boolean bold) {
        TextView t = label(value, size, color, bold);
        t.setGravity(Gravity.CENTER); return t;
    }
    private TextView card(String title) {
        TextView row = label(title, 15, text, false);
        row.setBackground(round(surface, 18)); row.setLineSpacing(dp(5), 1);
        row.setPadding(dp(18), dp(15), dp(14), dp(15));
        row.setCompoundDrawablePadding(dp(6)); return row;
    }
    private EditText field(String value, int input) {
        EditText edit = new EditText(this);
        edit.setSingleLine(); edit.setInputType(input); edit.setText(value);
        edit.setBackground(round(raised, 12)); edit.setTextColor(text); edit.setTextSize(15);
        edit.setPadding(dp(12), dp(12), dp(12), dp(12)); return edit;
    }
    private GradientDrawable round(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color); shape.setCornerRadius(dp(radius)); return shape;
    }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
