package com.netlimit.app;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.VpnService;
import android.os.*;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.util.*;

public class MainActivity extends Activity {
    static final int[] PRESETS = {0, 1, 8, 32, 64, 128, 256, 1024, 5120, 15360};
    static final int BLUE = Color.parseColor("#0381FE");
    int fg, card, chip;
    float d;
    SharedPreferences p;
    TextView toggle, speed, appsText;
    final Handler h = new Handler(Looper.getMainLooper());
    final List<Runnable> refreshers = new ArrayList<>();
    long lastD, lastU;

    int dp(int v) { return (int) (v * d); }
    GradientDrawable round(int color, int r) {
        GradientDrawable g = new GradientDrawable(); g.setColor(color); g.setCornerRadius(dp(r)); return g;
    }
    TextView text(String s, int sp, int color) {
        TextView t = new TextView(this); t.setText(s); t.setTextSize(sp); t.setTextColor(color); return t;
    }
    LinearLayout card(LinearLayout root) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(round(card, 26));
        c.setPadding(dp(18), dp(16), dp(18), dp(16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(12);
        root.addView(c, lp);
        return c;
    }

    @Override protected void onCreate(Bundle s) {
        super.onCreate(s);
        d = getResources().getDisplayMetrics().density;
        p = LimitVpn.prefs(this);
        boolean dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        int bg = Color.parseColor(dark ? "#000000" : "#F2F2F5");
        fg = Color.parseColor(dark ? "#F5F5F5" : "#111111");
        card = Color.parseColor(dark ? "#1C1C1E" : "#FFFFFF");
        chip = Color.parseColor(dark ? "#2F2F32" : "#ECECEF");
        if (getActionBar() != null) getActionBar().hide();
        getWindow().setStatusBarColor(bg);
        getWindow().setNavigationBarColor(bg);
        if (!dark) getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(bg);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(20), dp(14), dp(28));
        sv.addView(root);

        TextView title = text("속도 제한", 28, fg);
        title.setPadding(dp(10), 0, 0, dp(4));
        root.addView(title);

        LinearLayout top = card(root);
        speed = text("꺼짐", 17, fg);
        speed.setGravity(Gravity.CENTER);
        speed.setPadding(0, dp(6), 0, dp(14));
        top.addView(speed);
        toggle = text("", 18, Color.WHITE);
        toggle.setGravity(Gravity.CENTER);
        toggle.setTypeface(Typeface.DEFAULT_BOLD);
        toggle.setOnClickListener(v -> {
            if (LimitVpn.running != null) LimitVpn.stop(this);
            else {
                Intent i = VpnService.prepare(this);
                if (i != null) startActivityForResult(i, 1); else LimitVpn.start(this);
            }
        });
        top.addView(toggle, new LinearLayout.LayoutParams(-1, dp(54)));

        rateCard(root, "다운로드", "down", 128);
        rateCard(root, "업로드", "up", 0);

        LinearLayout apps = card(root);
        apps.addView(text("제한할 앱", 16, fg));
        appsText = text("", 14, BLUE);
        appsText.setPadding(0, dp(8), 0, dp(4));
        apps.addView(appsText);
        apps.setOnClickListener(v -> pickApps());
        showApps();

        TextView note = text("속도 변경은 바로 적용돼요. 다른 VPN과는 동시에 못 써요. DNS(주소 조회)는 제한하지 않아요.", 13, Color.GRAY);
        note.setPadding(dp(12), dp(14), dp(12), 0);
        root.addView(note);
        setContentView(sv);

        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2);
    }

    void rateCard(LinearLayout root, String name, String key, int def) {
        LinearLayout c = card(root);
        TextView head = text("", 16, fg);
        c.addView(head);
        List<TextView> chips = new ArrayList<>();
        Runnable refresh = () -> {
            int cur = p.getInt(key, def);
            head.setText(name + "  ·  " + LimitVpn.label(cur));
            for (int i = 0; i < PRESETS.length; i++) {
                boolean on = PRESETS[i] == cur;
                chips.get(i).setBackground(round(on ? BLUE : chip, 18));
                chips.get(i).setTextColor(on ? Color.WHITE : fg);
            }
        };
        LinearLayout row = null;
        for (int i = 0; i < PRESETS.length; i++) {
            if (i % 3 == 0 || i == 1) {
                row = new LinearLayout(this);
                LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
                rp.topMargin = dp(8);
                c.addView(row, rp);
            }
            final int v = PRESETS[i];
            TextView t = text(LimitVpn.label(v), 14, fg);
            t.setGravity(Gravity.CENTER);
            t.setOnClickListener(x -> set(key, v));
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, dp(40), 1);
            tp.setMargins(dp(3), 0, dp(3), 0);
            row.addView(t, tp);
            chips.add(t);
            if (i == 0) row = null;
        }
        LinearLayout in = new LinearLayout(this);
        in.setGravity(Gravity.CENTER_VERTICAL);
        in.setPadding(0, dp(10), 0, 0);
        EditText e = new EditText(this);
        e.setHint("직접 입력");
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setSingleLine();
        in.addView(e, new LinearLayout.LayoutParams(0, -2, 1));
        for (String unit : new String[]{"kbps", "Mbps"}) {
            TextView b = text(unit + " 적용", 14, Color.WHITE);
            b.setGravity(Gravity.CENTER);
            b.setBackground(round(BLUE, 18));
            b.setOnClickListener(x -> {
                try {
                    int n = Integer.parseInt(e.getText().toString());
                    if (n < 1 || n > 1000000) throw new NumberFormatException();
                    set(key, unit.equals("Mbps") ? (int) Math.min(n * 1024L, 10000000) : n);
                    e.setText(""); e.clearFocus();
                } catch (NumberFormatException ex) {
                    Toast.makeText(this, "1 이상의 숫자를 입력해 주세요", Toast.LENGTH_SHORT).show();
                }
            });
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(dp(92), dp(40));
            bp.leftMargin = dp(6);
            in.addView(b, bp);
        }
        c.addView(in);
        refreshers.add(refresh);
        refresh.run();
    }

    void set(String key, int v) {
        p.edit().putInt(key, v).apply();
        for (Runnable r : refreshers) r.run();
        LimitVpn s = LimitVpn.running;
        if (s != null) s.applyRates();
    }

    void showApps() {
        int n = p.getStringSet("apps", Collections.emptySet()).size();
        appsText.setText(n == 0 ? "모든 앱  ›" : n + "개 앱만  ›");
    }

    void pickApps() {
        PackageManager pm = getPackageManager();
        List<ResolveInfo> list = pm.queryIntentActivities(
            new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0);
        TreeMap<String, String> byName = new TreeMap<>();
        for (ResolveInfo r : list) {
            String pkg = r.activityInfo.packageName;
            if (!pkg.equals(getPackageName())) byName.put(r.loadLabel(pm) + "\u0000" + pkg, pkg);
        }
        String[] pkgs = byName.values().toArray(new String[0]);
        String[] names = new String[pkgs.length];
        boolean[] on = new boolean[pkgs.length];
        Set<String> sel = new HashSet<>(p.getStringSet("apps", Collections.emptySet()));
        int k = 0;
        for (String key : byName.keySet()) { names[k] = key.substring(0, key.indexOf('\0')); on[k] = sel.contains(pkgs[k]); k++; }
        new AlertDialog.Builder(this).setTitle("제한할 앱")
            .setMultiChoiceItems(names, on, (dl, i, c) -> { if (c) sel.add(pkgs[i]); else sel.remove(pkgs[i]); })
            .setPositiveButton("저장", (dl, w) -> saveApps(sel))
            .setNeutralButton("모든 앱", (dl, w) -> saveApps(new HashSet<>()))
            .setNegativeButton("취소", null).show();
    }

    void saveApps(Set<String> sel) {
        p.edit().putStringSet("apps", sel).apply();
        showApps();
        if (LimitVpn.running != null)
            Toast.makeText(this, "껐다 켜면 적용돼요", Toast.LENGTH_LONG).show();
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req == 1 && res == RESULT_OK) LimitVpn.start(this);
    }

    final Runnable tick = new Runnable() {
        public void run() {
            LimitVpn s = LimitVpn.running;
            if (s == null) {
                speed.setText("꺼짐"); toggle.setText("켜기"); toggle.setBackground(round(BLUE, 27));
                lastD = lastU = 0;
            } else {
                long dn = s.downBytes(), u = s.upBytes();
                speed.setText(String.format(Locale.US, "현재  ↓ %.1f kbps   ↑ %.1f kbps",
                    Math.max(0, dn - lastD) * 8 / 1000.0, Math.max(0, u - lastU) * 8 / 1000.0));
                lastD = dn; lastU = u;
                toggle.setText("끄기"); toggle.setBackground(round(Color.parseColor("#E0524D"), 27));
            }
            h.postDelayed(this, 1000);
        }
    };
    @Override protected void onResume() { super.onResume(); h.post(tick); }
    @Override protected void onPause() { super.onPause(); h.removeCallbacks(tick); }
}
