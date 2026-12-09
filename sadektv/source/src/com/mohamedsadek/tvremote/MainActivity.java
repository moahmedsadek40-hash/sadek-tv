package com.mohamedsadek.tvremote;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

public class MainActivity extends Activity {

    private static final int BG = 0xFF0E1116;
    private static final int CARD = 0xFF19212B;
    private static final int BTN = 0xFF243040;
    private static final int BTN_ON = 0xFF1E6E86;
    private static final int BTN_PRESSED = 0xFF3A4E66;
    private static final int TXT = 0xFFE8EEF5;
    private static final int MUTED = 0xFF93A4B8;
    private static final int WARN = 0xFFFF8A80;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private TvClient tv;
    private TextView status;
    private TextView details;
    private TextView deviceView;
    private LinearLayout connectPanel;
    private LinearLayout remotePanel;
    private LinearLayout foundBox;
    private EditText ipField;
    private EditText textField;
    private boolean suppressWatcher;
    private String currentHost = "";
    private final StringBuilder logBuf = new StringBuilder();
    private final java.text.SimpleDateFormat stamp =
            new java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US);


    private final TvClient.Callback cb = new TvClient.Callback() {
        public void onStatus(final String message) {
            ui.post(new Runnable() {
                public void run() {
                    if (status != null) {
                        status.setTextColor(MUTED);
                        status.setText(message);
                    }
                }
            });
        }

        public void onReady() {
            ui.post(new Runnable() {
                public void run() {
                    connectPanel.setVisibility(View.GONE);
                    remotePanel.setVisibility(View.VISIBLE);
                    status.setTextColor(MUTED);
                    status.setText("متصل. الأزرار شغالة.");
                }
            });
        }

        public void onError(final String message) {
            ui.post(new Runnable() {
                public void run() {
                    if (status != null) {
                        status.setTextColor(WARN);
                        status.setText(message);
                    }
                    if (details != null && tv instanceof LgTv) {
                        LgTv l = (LgTv) tv;
                        String d = l.lastDetail();
                        if (d == null || d.length() == 0) d = l.lastRaw();
                        if (d != null && d.length() > 0) {
                            details.setText(d);
                            details.setVisibility(View.VISIBLE);
                        }
                    }
                    if (remotePanel != null && connectPanel != null) {
                        remotePanel.setVisibility(View.GONE);
                        connectPanel.setVisibility(View.VISIBLE);
                    }
                }
            });
        }
    };

    private final TextWatcher watcher = new TextWatcher() {
        public void beforeTextChanged(CharSequence s, int st, int c, int a) { }
        public void onTextChanged(CharSequence s, int start, int before, int count) {
            if (suppressWatcher) return;
            if (tv == null || !tv.liveTyping()) return;
            if (count > 0) {
                tv.insertText(s.subSequence(start, start + count).toString());
            } else if (before > 0) {
                tv.deleteChars(before);
            }
        }
        public void afterTextChanged(Editable s) { }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("tvremote", MODE_PRIVATE);
        Window w = getWindow();
        w.setStatusBarColor(0xFF080B0F);
        w.setNavigationBarColor(0xFF080B0F);
        setContentView(buildUi());

        String host = prefs.getString("last_host", null);
        String brand = prefs.getString("last_brand", null);
        if (host != null && host.length() > 0) {
            connectTo(host, brand == null ? Discovery.BRAND_LG : brand);
        } else {
            scan();
        }
    }

    @Override
    protected void onDestroy() {
        if (tv != null) tv.close();
        tv = null;
        super.onDestroy();
    }

    // ---------- UI ----------

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics());
    }

    /** Keeps what the app did, so a problem can be sent instead of described. */
    private void trace(String line) {
        synchronized (logBuf) {
            logBuf.append(stamp.format(new java.util.Date())).append("  ").append(line).append('\n');
            if (logBuf.length() > 30000) logBuf.delete(0, logBuf.length() - 20000);
        }
    }

    private void shareLog() {
        String body;
        synchronized (logBuf) { body = logBuf.toString(); }
        android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(android.content.Intent.EXTRA_SUBJECT, "Sadek Tv log");
        i.putExtra(android.content.Intent.EXTRA_TEXT, body);
        try {
            startActivity(android.content.Intent.createChooser(i, "ابعت السجل"));
        } catch (Exception ignored) { }
    }

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        root.setPadding(dp(12), dp(14), dp(12), dp(20));
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = new TextView(this);
        title.setText("Sadek Tv 1.2");
        title.setTextColor(TXT);
        title.setTextSize(22);
        title.setGravity(Gravity.RIGHT);
        root.addView(title);

        status = new TextView(this);
        status.setTextColor(MUTED);
        status.setTextSize(14);
        status.setPadding(0, dp(4), 0, dp(10));
        status.setGravity(Gravity.RIGHT);
        status.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) { shareLog(); return true; }
        });
        root.addView(status);

        details = new TextView(this);
        details.setTextColor(0xFFFFB4A9);
        details.setTextSize(11);
        details.setTypeface(android.graphics.Typeface.MONOSPACE);
        details.setPadding(0, 0, 0, dp(8));
        details.setGravity(Gravity.RIGHT);
        details.setTextIsSelectable(true);
        details.setVisibility(View.GONE);
        root.addView(details);

        TextView logHint = new TextView(this);
        logHint.setText("لو حصلت مشكلة: اضغط مطول على السطر اللي فوق وابعت السجل.");
        logHint.setTextColor(MUTED);
        logHint.setTextSize(12);
        logHint.setGravity(Gravity.RIGHT);
        root.addView(logHint);

        connectPanel = new LinearLayout(this);
        connectPanel.setOrientation(LinearLayout.VERTICAL);
        root.addView(connectPanel, matchWrap());

        TextView pick = new TextView(this);
        pick.setText("التليفزيونات اللي على نفس الشبكة:");
        pick.setTextColor(TXT);
        pick.setTextSize(16);
        pick.setPadding(0, dp(4), 0, dp(6));
        pick.setGravity(Gravity.RIGHT);
        connectPanel.addView(pick);

        foundBox = new LinearLayout(this);
        foundBox.setOrientation(LinearLayout.VERTICAL);
        connectPanel.addView(foundBox, matchWrap());

        LinearLayout scanRow = new LinearLayout(this);
        scanRow.setOrientation(LinearLayout.HORIZONTAL);
        scanRow.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        connectPanel.addView(scanRow, matchWrap());
        Button rescan = button("بحث تاني", false, 46);
        rescan.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { scan(); }
        });
        scanRow.addView(rescan);

        Button sendLog = button("ابعت السجل", false, 46);
        sendLog.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { shareLog(); }
        });
        scanRow.addView(sendLog);

        TextView manual = new TextView(this);
        manual.setText("أو اكتب IP التليفزيون:");
        manual.setTextColor(MUTED);
        manual.setTextSize(14);
        manual.setPadding(0, dp(14), 0, dp(6));
        manual.setGravity(Gravity.RIGHT);
        connectPanel.addView(manual);

        LinearLayout ipRow = new LinearLayout(this);
        ipRow.setOrientation(LinearLayout.HORIZONTAL);
        ipRow.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        connectPanel.addView(ipRow, matchWrap());

        ipField = new EditText(this);
        ipField.setHint("192.168.1.5");
        ipField.setHintTextColor(0xFF6B7C90);
        ipField.setTextColor(TXT);
        ipField.setTextSize(16);
        ipField.setSingleLine(true);
        ipField.setInputType(InputType.TYPE_CLASS_TEXT);
        ipField.setGravity(Gravity.CENTER);
        ipField.setBackground(fieldBg());
        LinearLayout.LayoutParams ipLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ipLp.setMargins(dp(3), dp(3), dp(3), dp(3));
        ipRow.addView(ipField, ipLp);

        Button go = button("اتصال", true, 46);
        go.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                String ip = ipField.getText().toString().trim();
                if (ip.length() == 0) {
                    status.setTextColor(WARN);
                    status.setText("اكتب IP التليفزيون الأول");
                    return;
                }
                connectManual(ip);
            }
        });
        ipRow.addView(go);

        TextView hint = new TextView(this);
        String myIp = myIp();
        hint.setText(myIp == null
                ? "الموبايل والتليفزيون لازم يكونوا على نفس شبكة الواي فاي."
                : "شبكتك: " + myIp + " - التليفزيون لازم يكون على نفس الشبكة.");
        hint.setTextColor(MUTED);
        hint.setTextSize(13);
        hint.setPadding(0, dp(12), 0, 0);
        hint.setGravity(Gravity.RIGHT);
        connectPanel.addView(hint);

        remotePanel = new LinearLayout(this);
        remotePanel.setOrientation(LinearLayout.VERTICAL);
        remotePanel.setVisibility(View.GONE);
        root.addView(remotePanel, matchWrap());

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        remotePanel.addView(topRow, matchWrap());

        deviceView = new TextView(this);
        deviceView.setTextColor(TXT);
        deviceView.setTextSize(15);
        deviceView.setGravity(Gravity.CENTER_VERTICAL | Gravity.RIGHT);
        LinearLayout.LayoutParams devLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        topRow.addView(deviceView, devLp);

        Button change = button("تغيير", false, 40);
        LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(dp(96),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        topRow.addView(change, chLp);
        change.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (tv != null) tv.close();
                tv = null;
                remotePanel.setVisibility(View.GONE);
                connectPanel.setVisibility(View.VISIBLE);
                scan();
            }
        });

        LinearLayout pad = new LinearLayout(this);
        pad.setOrientation(LinearLayout.VERTICAL);
        pad.setBackground(cardBg());
        pad.setPadding(dp(6), dp(6), dp(6), dp(6));
        LinearLayout.LayoutParams padLp = matchWrap();
        padLp.topMargin = dp(10);
        remotePanel.addView(pad, padLp);

        padRow(pad, null, TvClient.UP, null);
        padRow(pad, TvClient.LEFT, TvClient.OK, TvClient.RIGHT);
        padRow(pad, null, TvClient.DOWN, null);

        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        LinearLayout.LayoutParams navLp = matchWrap();
        navLp.topMargin = dp(8);
        remotePanel.addView(nav, navLp);
        nav.addView(key("رجوع", TvClient.BACK, false, 14));
        nav.addView(key("الرئيسية", TvClient.HOME, false, 14));
        nav.addView(key("القائمة", TvClient.MENU, false, 14));
        nav.addView(key("معلومات", TvClient.INFO, false, 14));

        LinearLayout vol = new LinearLayout(this);
        vol.setOrientation(LinearLayout.HORIZONTAL);
        vol.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        LinearLayout.LayoutParams volLp = matchWrap();
        volLp.topMargin = dp(8);
        remotePanel.addView(vol, volLp);
        vol.addView(key("صوت +", TvClient.VOLUP, false, 15));
        vol.addView(key("صوت -", TvClient.VOLDOWN, false, 15));
        vol.addView(key("كتم", TvClient.MUTE, false, 15));

        LinearLayout ch = new LinearLayout(this);
        ch.setOrientation(LinearLayout.HORIZONTAL);
        ch.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        LinearLayout.LayoutParams chLp2 = matchWrap();
        chLp2.topMargin = dp(8);
        remotePanel.addView(ch, chLp2);
        ch.addView(key("قناة +", TvClient.CHUP, false, 15));
        ch.addView(key("قناة -", TvClient.CHDOWN, false, 15));
        Button power = button("إطفاء", false, 52);
        power.setTextSize(15);
        power.setSingleLine(true);
        power.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { askPower(); }
        });
        ch.addView(power);

        LinearLayout play = new LinearLayout(this);
        play.setOrientation(LinearLayout.HORIZONTAL);
        play.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        LinearLayout.LayoutParams playLp = matchWrap();
        playLp.topMargin = dp(8);
        remotePanel.addView(play, playLp);
        play.addView(key("⏪", TvClient.REW, false, 18));
        play.addView(key("▶", TvClient.PLAY, false, 18));
        play.addView(key("⏸", TvClient.PAUSE, false, 18));
        play.addView(key("⏩", TvClient.FF, false, 18));

        LinearLayout kb = new LinearLayout(this);
        kb.setOrientation(LinearLayout.VERTICAL);
        kb.setBackground(cardBg());
        kb.setPadding(dp(10), dp(10), dp(10), dp(10));
        LinearLayout.LayoutParams kbLp = matchWrap();
        kbLp.topMargin = dp(12);
        remotePanel.addView(kb, kbLp);

        TextView kbTitle = new TextView(this);
        kbTitle.setText("الكيبورد");
        kbTitle.setTextColor(TXT);
        kbTitle.setTextSize(16);
        kbTitle.setGravity(Gravity.RIGHT);
        kb.addView(kbTitle);

        TextView kbHint = new TextView(this);
        kbHint.setText("افتح خانة الكتابة على التليفزيون الأول (زي بحث يوتيوب)، وبعدين اكتب هنا. "
                + "كل حرف بيظهر على التليفزيون.");
        kbHint.setTextColor(MUTED);
        kbHint.setTextSize(13);
        kbHint.setPadding(0, dp(4), 0, dp(8));
        kbHint.setGravity(Gravity.RIGHT);
        kb.addView(kbHint);

        textField = new EditText(this);
        textField.setHint("اكتب هنا...");
        textField.setHintTextColor(0xFF6B7C90);
        textField.setTextColor(TXT);
        textField.setTextSize(18);
        textField.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        textField.setBackground(fieldBg());
        textField.setPadding(dp(10), dp(10), dp(10), dp(10));
        textField.addTextChangedListener(watcher);
        kb.addView(textField, matchWrap());

        LinearLayout kbRow = new LinearLayout(this);
        kbRow.setOrientation(LinearLayout.HORIZONTAL);
        kbRow.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        LinearLayout.LayoutParams kbRowLp = matchWrap();
        kbRowLp.topMargin = dp(8);
        kb.addView(kbRow, kbRowLp);

        Button send = button("إرسال", true, 48);
        send.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { sendTyped(); }
        });
        kbRow.addView(send);

        Button del = button("مسح حرف", false, 48);
        del.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { backspace(); }
        });
        kbRow.addView(del);

        return scroll;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private GradientDrawable cardBg() {
        GradientDrawable g = new GradientDrawable();
        g.setColor(CARD);
        g.setCornerRadius(dp(16));
        return g;
    }

    private GradientDrawable fieldBg() {
        GradientDrawable g = new GradientDrawable();
        g.setColor(BTN);
        g.setCornerRadius(dp(12));
        g.setStroke(dp(1), 0xFF3A4A5E);
        return g;
    }

    private Button button(String label, boolean accent, int heightDp) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(TXT);
        b.setTextSize(16);
        b.setAllCaps(false);
        b.setMinHeight(0);
        b.setMinWidth(0);
        b.setPadding(dp(4), 0, dp(4), 0);
        int normal = accent ? BTN_ON : BTN;
        b.setBackgroundTintList(new ColorStateList(
                new int[][] { { android.R.attr.state_pressed }, { } },
                new int[] { BTN_PRESSED, normal }));
        b.setLayoutParams(new LinearLayout.LayoutParams(0, dp(heightDp), 1f));
        return b;
    }

    private void padRow(LinearLayout pad, String left, String mid, String right) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        pad.addView(row, matchWrap());
        row.addView(cell(left, 56));
        row.addView(cell(mid, 56));
        row.addView(cell(right, 56));
    }

    private View cell(String keyName, int heightDp) {
        if (keyName == null) {
            View v = new View(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(heightDp), 1f);
            lp.setMargins(dp(3), dp(3), dp(3), dp(3));
            v.setLayoutParams(lp);
            return v;
        }
        String label;
        boolean accent = false;
        if (TvClient.UP.equals(keyName)) label = "▲";
        else if (TvClient.DOWN.equals(keyName)) label = "▼";
        else if (TvClient.LEFT.equals(keyName)) label = "◀";
        else if (TvClient.RIGHT.equals(keyName)) label = "▶";
        else { label = "OK"; accent = true; }
        return key(label, keyName, accent, 18);
    }

    private Button key(String label, final String keyName, boolean accent, int textSize) {
        Button b = button(label, accent, 52);
        b.setTextSize(textSize);
        b.setSingleLine(true);
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { sendKey(keyName); }
        });
        return b;
    }

    // ---------- actions ----------

    private void sendKey(String keyName) {
        if (tv == null) {
            status.setTextColor(WARN);
            status.setText("اتصل بالتليفزيون الأول");
            return;
        }
        tv.button(keyName);
    }

    private void askPower() {
        if (tv == null) {
            status.setTextColor(WARN);
            status.setText("اتصل بالتليفزيون الأول");
            return;
        }
        new AlertDialog.Builder(this)
                .setMessage("تقفل التليفزيون؟")
                .setPositiveButton("أقفل", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { tv.button(TvClient.POWER); }
                })
                .setNegativeButton("إلغاء", null)
                .show();
    }

    private void sendTyped() {
        if (tv == null) {
            status.setTextColor(WARN);
            status.setText("اتصل بالتليفزيون الأول");
            return;
        }
        if (tv.liveTyping()) {
            tv.enter();
        } else {
            String s = textField.getText().toString();
            if (s.length() > 0) tv.insertText(s);
            tv.enter();
        }
    }

    private void backspace() {
        if (tv == null) return;
        if (tv.liveTyping()) {
            Editable e = textField.getText();
            if (e.length() > 0) {
                suppressWatcher = true;
                e.delete(e.length() - 1, e.length());
                suppressWatcher = false;
            }
        }
        tv.deleteChars(1);
    }

    private void scan() {
        foundBox.removeAllViews();
        status.setTextColor(MUTED);
        status.setText("بيدور على تليفزيونات على نفس الشبكة...");
        new Thread(new Runnable() {
            public void run() {
                final List<Discovery.Device> found = Discovery.scan(3200);
                ui.post(new Runnable() {
                    public void run() { showFound(found); }
                });
            }
        }, "discovery").start();
    }

    private void showFound(List<Discovery.Device> found) {
        foundBox.removeAllViews();
        if (found.isEmpty()) {
            status.setTextColor(MUTED);
            status.setText("مالقيتش تليفزيون لوحده. اكتب IP التليفزيون تحت، أو اتأكد إن الاتنين على نفس الواي فاي.");
            return;
        }
        status.setTextColor(MUTED);
        status.setText("اختار التليفزيون بتاعك:");
        for (int i = 0; i < found.size(); i++) {
            final Discovery.Device d = found.get(i);
            Button b = button(d.label(), false, 52);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
            lp.setMargins(0, dp(4), 0, dp(4));
            b.setLayoutParams(lp);
            b.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { connectTo(d.host, d.brand); }
            });
            foundBox.addView(b);
        }
    }

    private void connectManual(final String ip) {
        status.setTextColor(MUTED);
        status.setText("بيسأل التليفزيون...");
        new Thread(new Runnable() {
            public void run() {
                final Discovery.Device d = Discovery.identify(ip);
                ui.post(new Runnable() {
                    public void run() {
                        if (d.brand == null || Discovery.BRAND_UNKNOWN.equals(d.brand)) {
                            status.setTextColor(WARN);
                            status.setText("مفيش رد من " + ip + " على البورت المعتاد.");
                            askBrand(ip);
                        } else {
                            connectTo(ip, d.brand);
                        }
                    }
                });
            }
        }, "identify").start();
    }

    private void askBrand(final String ip) {
        new AlertDialog.Builder(this)
                .setMessage("نجرب التليفزيون على " + ip + " كنوع إيه؟")
                .setPositiveButton("LG", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { connectTo(ip, Discovery.BRAND_LG); }
                })
                .setNegativeButton("Samsung", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { connectTo(ip, Discovery.BRAND_SAMSUNG); }
                })
                .setNeutralButton("إلغاء", null)
                .show();
    }

    private String myIp() {
        try {
            java.util.Enumeration<java.net.NetworkInterface> ifs =
                    java.net.NetworkInterface.getNetworkInterfaces();
            while (ifs.hasMoreElements()) {
                java.net.NetworkInterface ni = ifs.nextElement();
                if (ni == null || !ni.isUp() || ni.isLoopback()) continue;
                java.util.Enumeration<java.net.InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    java.net.InetAddress a = addrs.nextElement();
                    if (a instanceof java.net.Inet4Address && a.isSiteLocalAddress()) {
                        return a.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) { }
        return null;
    }

    private void connectTo(final String host, final String brand) {
        if (tv != null) tv.close();
        tv = null;
        currentHost = host;
        String brandLabel = Discovery.BRAND_SAMSUNG.equals(brand) ? "Samsung" : "LG";
        deviceView.setText(brandLabel + " - " + host);
        prefs.edit().putString("last_host", host).putString("last_brand", brand).apply();
        Store store = new Store() {
            public String get(String key) { return prefs.getString(host + "|" + key, null); }
            public void put(String key, String value) {
                prefs.edit().putString(host + "|" + key, value).apply();
            }
        };
        if (Discovery.BRAND_SAMSUNG.equals(brand)) {
            tv = new SamsungTv(host, 8001, store, cb);
        } else {
            tv = new LgTv(host, 3000, store, cb);
        }
        if (tv instanceof LgTv) {
            ((LgTv) tv).setLog(new TvLog() {
                public void log(String line) { trace(line); }
            });
        }
        remotePanel.setVisibility(View.GONE);
        connectPanel.setVisibility(View.VISIBLE);
        status.setTextColor(MUTED);
        status.setText("بيتصل بـ " + host + " ...");
        tv.connect();
    }
}
