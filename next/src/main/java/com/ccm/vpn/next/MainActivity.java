package com.ccm.vpn.next;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.VpnService;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public final class MainActivity extends Activity {
    private static volatile MainActivity current;
    private ProxySettings settings;
    private TextView status, speed;
    private EditText host, localPort;
    private RadioButton global, apps, port;
    private RadioGroup modeGroup;
    private ListView appList;
    private final List<ApplicationInfo> launchable = new ArrayList<>();
    private final List<String> selected = new ArrayList<>();

    public static void emitState(String text) { MainActivity m = current; if (m != null) m.runOnUiThread(() -> m.status.setText(text)); }
    public static void emitStats(String text) { MainActivity m = current; if (m != null) m.runOnUiThread(() -> m.speed.setText(text)); }
    public static void emitError(String text) { emitState(text); }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state); current = this; settings = new ProxySettings(this); buildUi();
    }
    private void buildUi() {
        int pad = dp(18); LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(pad, pad, pad, pad); root.setBackgroundColor(Color.rgb(14,17,24));
        TextView title = text("CCMVPN Next", 26, Color.WHITE); root.addView(title, new LinearLayout.LayoutParams(-1, dp(48)));
        status = text("未连接", 16, Color.LTGRAY); speed = text("↑ 0.00 MB/s  ↓ 0.00 MB/s", 14, Color.GRAY); root.addView(status); root.addView(speed);
        host = field("远端 hostname", settings.host(), false); localPort = field("本地端口（隧道使用）", String.valueOf(settings.localPort()), true); root.addView(host); root.addView(localPort);
        modeGroup = new RadioGroup(this); modeGroup.setOrientation(RadioGroup.HORIZONTAL); modeGroup.setGravity(Gravity.CENTER_VERTICAL); global = radio("全局模式", true); apps = radio("分应用代理", false); port = radio("仅端口", false); modeGroup.addView(global); modeGroup.addView(apps); modeGroup.addView(port); root.addView(modeGroup);
        appList = new ListView(this); appList.setChoiceMode(ListView.CHOICE_MODE_MULTIPLE); loadApps(); appList.setVisibility(View.GONE); root.addView(appList, new LinearLayout.LayoutParams(-1, dp(210)));
        Button connect = new Button(this); connect.setText("连接"); connect.setOnClickListener(v -> requestVpn()); root.addView(connect);
        Button disconnect = new Button(this); disconnect.setText("断开"); disconnect.setOnClickListener(v -> stopVpn()); root.addView(disconnect);
        modeGroup.setOnCheckedChangeListener((group, checkedId) -> appList.setVisibility(checkedId == apps.getId() ? View.VISIBLE : View.GONE));
        ScrollView scroll = new ScrollView(this); scroll.addView(root); setContentView(scroll);
    }
    private void requestVpn() {
        Mode mode = selectedMode(); String appText = selectedPackages();
        settings.save(host.getText().toString().trim(), number(localPort,1081), mode, appText);
        if (mode == Mode.PORT) { startVpn(null); return; }
        Intent permission = VpnService.prepare(this); if (permission != null) startActivityForResult(permission, 42); else startVpn(mode);
    }
    @Override protected void onActivityResult(int request, int result, Intent data) { super.onActivityResult(request,result,data); if (request == 42 && result == RESULT_OK) startVpn(selectedMode()); }
    private void startVpn(Mode mode) {
        Intent i = new Intent(this, CcmVpnService.class).setAction(CcmVpnService.ACTION_START)
                .putExtra(CcmVpnService.EXTRA_MODE, (mode == null ? Mode.PORT : mode).name()).putExtra(CcmVpnService.EXTRA_HOST, host.getText().toString().trim())
                .putExtra(CcmVpnService.EXTRA_LOCAL_PORT, number(localPort,1081)).putExtra(CcmVpnService.EXTRA_APPS, selectedPackages());
        if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
    }
    private void stopVpn() { startService(new Intent(this, CcmVpnService.class).setAction(CcmVpnService.ACTION_STOP)); }
    private void loadApps() {
        String savedApps = settings.apps(); if (!savedApps.isBlank()) selected.addAll(java.util.Arrays.asList(savedApps.split("\\n")));
        launchable.clear();
        android.content.Intent query = new android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER);
        for (android.content.pm.ResolveInfo r : getPackageManager().queryIntentActivities(query, 0)) if (r.activityInfo != null && launchable.stream().noneMatch(a -> a.packageName.equals(r.activityInfo.packageName))) launchable.add(r.activityInfo.applicationInfo);
        launchable.sort(Comparator.comparing(a -> String.valueOf(getPackageManager().getApplicationLabel(a))));
        String[] names = new String[launchable.size()]; for (int i=0;i<names.length;i++) names[i] = getPackageManager().getApplicationLabel(launchable.get(i)) + "\n" + launchable.get(i).packageName;
        appList.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_list_item_multiple_choice, names));
        for(int i=0;i<launchable.size();i++) appList.setItemChecked(i, selected.contains(launchable.get(i).packageName));
        appList.setOnItemClickListener((p,v,pos,id) -> { String pkg=launchable.get(pos).packageName; if (((ListView)p).isItemChecked(pos)) { if(!selected.contains(pkg))selected.add(pkg); } else selected.remove(pkg); });
    }
    private String selectedPackages() { return String.join("\n", selected); }
    private Mode selectedMode() { return global.isChecked()?Mode.GLOBAL:apps.isChecked()?Mode.APPS:Mode.PORT; }
    private EditText field(String hint,String value,boolean numeric) { EditText e=new EditText(this);e.setHint(hint);e.setText(value);e.setTextColor(Color.WHITE);e.setHintTextColor(Color.GRAY);e.setSingleLine();if(numeric)e.setInputType(InputType.TYPE_CLASS_NUMBER);e.setPadding(0,4,0,4);return e; }
    private RadioButton radio(String text,boolean checked) { RadioButton r=new RadioButton(this);r.setId(View.generateViewId());r.setText(text);r.setTextColor(Color.WHITE);r.setTextSize(12);r.setChecked(checked);return r; }
    private TextView text(String value,int size,int color) { TextView t=new TextView(this);t.setText(value);t.setTextSize(size);t.setTextColor(color);t.setPadding(0,4,0,4);return t; }
    private int number(EditText e,int fallback) { try { return Integer.parseInt(e.getText().toString()); } catch(Exception ignored) { return fallback; } }
    private int dp(int n) { return (int)(n*getResources().getDisplayMetrics().density+0.5f); }
    @Override protected void onDestroy() { if (current == this) current=null; super.onDestroy(); }
}
