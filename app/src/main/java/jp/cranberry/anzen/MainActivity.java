package jp.cranberry.anzen;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final int REQ = 11, REQ_NOTIF = 12, REQ_AUTO = 13, REQ_AUTO_BG = 14, CELEBRATE_OVER = 95, CAUTION_BELOW = 70;
    private static final int INK = 0xFF152033, MUTED = 0xFF5D6A7E, BG = 0xFFEEF1F5, ACCENT = 0xFF1B5FC4,
            GOOD = 0xFF1A8A54, WARN = 0xFFB97400, BAD = 0xFFC9342B;

    private final Handler h = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private LinearLayout box;
    private String screen = "idle";
    private EditText nameEdit;
    private TextView msg, vSpeed, vScore, vFlash, vCounts, vStats, vGps, vSend;
    private Button resend;
    private TextView vTeam;
    private JSONObject lastResult;
    private LinearLayout alarmCard;
    private TextView vNotif, vAuto;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!"drive".equals(screen)) return;
            updateDrive();
            h.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("anzen", Context.MODE_PRIVATE);
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(BG);
        sv.setFillViewport(true);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = dp(16);
        box.setPadding(p, p, p, p);
        sv.addView(box, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(sv);
        if (DriveService.trip != null && DriveService.running) showDrive();
        else if (!resumeSaved()) showIdle();
        Uploader.sendPending(this, null);
        ReminderReceiver.schedule(this);
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        ReminderReceiver.schedule(this);
        ReminderReceiver.due(this);
        Uploader.diag(this, 60 * 60 * 1000L);
        if (alarmCard != null && ReminderReceiver.exactAllowed(this)) alarmCard.setVisibility(View.GONE);
        updateNotif();
        updateAuto();
        AutoStart.register(this);
        maybeAutoAsk();
        if ("idle".equals(screen)) puddingBanner();
        if ("drive".equals(screen)) {
            h.removeCallbacks(tick);
            h.post(tick);
        }
    }

    @Override
    protected void onPause() {
        h.removeCallbacks(tick);
        super.onPause();
    }

    /** 途中で止まった計測があれば、続きから再開する（古いものは保存できたところまでを結果にする）。再開したら true。 */
    private boolean resumeSaved() {
        Trip s = DriveService.loadSaved(this);
        if (s == null) return false;
        if (DriveService.stale(s)) {
            Uploader.add(this, DriveService.buildResult(s, s.savedAt > s.startWall ? s.savedAt : s.startWall));
            DriveService.clearSaved(this);
            DriveService.error = "前回の計測は途中で止まっていたため、保存できたところまでを結果として送信しました。";
            return false;
        }
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return false;
        try {
            DriveService.trip = s;
            DriveService.error = null;
            startForegroundService(new Intent(this, DriveService.class));
            showDrive();
            return true;
        } catch (Exception e) {
            DriveService.trip = null;
            return false;
        }
    }

    // ---------- 部品 ----------
    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private TextView tv(String s, int sp, boolean bold, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.WHITE);
        g.setCornerRadius(dp(14));
        g.setStroke(dp(1), 0xFFD5DBE5);
        c.setBackground(g);
        int p = dp(16);
        c.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(14);
        box.addView(c, lp);
        return c;
    }

    private void add(LinearLayout parent, View v, int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topDp);
        parent.addView(v, lp);
    }

    private Button btn(String s, int bg, int fg, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(18);
        b.setTextColor(fg);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        GradientDrawable g = new GradientDrawable();
        g.setColor(bg);
        g.setCornerRadius(dp(14));
        if (bg == Color.WHITE) g.setStroke(dp(1), 0xFFD5DBE5);
        b.setBackground(g);
        b.setPadding(dp(12), dp(16), dp(12), dp(16));
        b.setOnClickListener(l);
        return b;
    }

    private void header() {
        box.removeAllViews();
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        box.addView(tv("安全運転チェック", 20, true, INK), lp);
    }

    private static String fmtTime(long sec) {
        if (sec < 0) sec = 0;
        long hh = sec / 3600, mm = sec % 3600 / 60, ss = sec % 60;
        return hh > 0 ? String.format(Locale.US, "%d:%02d:%02d", hh, mm, ss) : String.format(Locale.US, "%d:%02d", mm, ss);
    }

    private static String fmtDate(long ms) {
        return new SimpleDateFormat("M/d H:mm", Locale.JAPAN).format(new Date(ms));
    }

    // ---------- 開始前 ----------
    private void showIdle() {
        screen = "idle";
        h.removeCallbacks(tick);
        header();
        puddingBanner();
        updateCard();
        batteryCard();
        alarmCard();
        LinearLayout c = card();
        c.addView(tv("速度の基準　60km/h（一般道の法定最高速度）", 14, true, MUTED));
        add(c, tv("スタッフ名（必須・氏名を入力）", 13, false, MUTED), 12);
        nameEdit = new EditText(this);
        nameEdit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PERSON_NAME);
        nameEdit.setSingleLine(true);
        nameEdit.setText(prefs.getString("driver", ""));
        add(c, nameEdit, 2);
        add(c, btn("運転開始", ACCENT, Color.WHITE, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startDrive();
            }
        }), 10);
        msg = tv("", 14, false, BAD);
        msg.setVisibility(View.GONE);
        add(c, msg, 8);
        if (nameMiss()) add(c, tv(NAME_WARN, 14, true, WARN), 8);
        if (DriveService.error != null) {
            msg.setText(DriveService.error);
            msg.setVisibility(View.VISIBLE);
            DriveService.error = null;
        }
        add(c, tv("朝、最初の出発前に「運転開始」を1回押してください。開始後はGoogleマップなど他のアプリを使っても、画面を消しても、訪問中も計測は続きます。業務が終わったら、このアプリに戻って「運転終了」を押してください。押し忘れた場合は17:20に自動で終了し、結果を送信します（17:20以降に始めた計測は18:10に終了します）。走行中は操作しないでください。", 13, false, MUTED), 10);

        LinearLayout s = card();
        s.addView(tv("採点方法（100点から減点）", 14, true, MUTED));
        add(s, tv("急ブレーキ　−5点／回\n急加速　−3点／回\n急ハンドル　−3点／回\n60km/hを超えて走行　−1点／5秒\n\n1日の合計を、走行距離15kmあたりの減点に直して採点します（15km未満の日は減点をそのまま使います）。\n時速15km未満での急加速・急ブレーキは、誤検知を防ぐため数えません。\n時速80km以上が30秒続いた区間は高速道路とみなし、上限を100km/hとして採点します。", 15, false, INK), 8);

        myCard();
        teamCard();

        LinearLayout hc = card();
        hc.addView(tv("走行履歴", 14, true, MUTED));
        JSONArray a = Uploader.mine(this);
        if (a.length() == 0) {
            add(hc, tv("まだ記録がありません。", 14, false, MUTED), 8);
        }
        for (int i = 0; i < a.length() && i < 15; i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            String st = o.optString("status");
            String line = o.optInt("score") + "点　" + fmtDate(o.optLong("date")) + "　"
                    + String.format(Locale.US, "%.1f", o.optDouble("dist") / 1000) + "km・" + fmtTime(o.optLong("dur"))
                    + "\n急ブレーキ" + o.optInt("brake") + " 急加速" + o.optInt("accel") + " 急ハンドル" + o.optInt("corner")
                    + " 超過" + o.optInt("overSec") + "秒" + ("pending".equals(st) ? "・未送信" : "");
            add(hc, tv(line, 14, false, INK), 10);
        }
        long uc = prefs.getLong("userChangedAt", 0);
        if (uc > 0) add(hc, tv("使用者変更　" + fmtDate(uc) + "（前の使用者 " + prefs.getString("prevDriver", "") + "）", 12, false, MUTED), 12);
        add(hc, btn("使用者を変更する（端末を別のスタッフに渡すとき）", INK, Color.WHITE, new View.OnClickListener() {
            @Override
            public void onClick(View x) {
                userChangeDialog();
            }
        }), 10);
        add(hc, tv("バージョン 1.24", 12, false, MUTED), 12);

        autoCard();
        notifCard();
    }

    // ---------- 使用者の変更（端末を別のスタッフに渡したとき） ----------
    private boolean sameUser(String name) {
        String old = prefs.getString("driver", "").trim();
        return old.isEmpty() || old.equals(name.trim());
    }

    /** 名前が前と違うときは確認し、「変更する」で端末内の前の人の記録を消して新しい使用者として始める。 */
    private void askUserChange(final String name, final Runnable then) {
        final String old = prefs.getString("driver", "").trim();
        if (DriveService.running) {
            android.widget.Toast.makeText(this, "計測中は使用者を変更できません。「運転終了」のあとに変更してください", android.widget.Toast.LENGTH_LONG).show();
            if (nameEdit != null) nameEdit.setText(old);
            return;
        }
        new android.app.AlertDialog.Builder(this)
                .setTitle("使用者の変更")
                .setMessage("この端末の使用者を「" + old + "」さんから「" + name + "」さんに変更しますか？\n\n"
                        + "端末に残っている前の人の記録・連続日数・注意の判定は消え、新しい使用者として始まります。"
                        + "送信済みの記録は集計にそのまま残ります。\n\n"
                        + "同じ人が名前の書き方を直すだけの場合は「名前の修正」を押してください（記録はそのまま残ります）。")
                .setNeutralButton("名前の修正", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int w) {
                        Uploader.rename(MainActivity.this, old, name);
                        prefs.edit().putString("driver", name).remove("nameChecked").remove("nameMiss").apply();
                        checkName(name);
                        Uploader.diag(MainActivity.this, 0);
                        if (then != null) then.run();
                    }
                })
                .setPositiveButton("変更する", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int w) {
                        changeUser(old, name);
                        if (then != null) then.run();
                    }
                })
                .setNegativeButton("やめる", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int w) {
                        if (nameEdit != null) nameEdit.setText(old);
                    }
                })
                .setCancelable(false)
                .show();
    }

    private void changeUser(String old, final String name) {
        // 前の人の途中で止まった計測があれば、保存できたところまでを前の人の結果にする
        Trip left = DriveService.loadSaved(this);
        if (left != null) Uploader.add(this, DriveService.buildResult(left, left.savedAt > left.startWall ? left.savedAt : left.startWall));
        // 前の人の未送信分は、前の人の名前のまま先に送る
        Uploader.sendPending(this, null);
        DriveService.clearSaved(this);
        DriveService.trip = null;
        prefs.edit()
                .putString("driver", name)
                .putString("prevDriver", old)
                .putLong("userChangedAt", System.currentTimeMillis())
                .remove("warnFor").remove("bannerDay").remove("nameChecked").remove("nameMiss")
                .remove("puddingText").remove("rem830Day").remove("rem1300Day").remove("lastStart")
                .apply();
        Uploader.dropOthers(this, name);
        checkName(name);
        Uploader.diag(this, 0);
        android.widget.Toast.makeText(this, "使用者を「" + name + "」さんに変更しました", android.widget.Toast.LENGTH_LONG).show();
    }

    /** 設定欄の「使用者を変更する」：新しい名前を入力してもらう */
    private void userChangeDialog() {
        final EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PERSON_NAME);
        e.setSingleLine(true);
        e.setHint("新しい使用者の氏名");
        new android.app.AlertDialog.Builder(this)
                .setTitle("使用者を変更する")
                .setMessage("現在の使用者　" + prefs.getString("driver", "（未登録）"))
                .setView(e)
                .setPositiveButton("次へ", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int w) {
                        String n = e.getText().toString().trim();
                        if (n.isEmpty() || sameUser(n) && !prefs.getString("driver", "").isEmpty()) return;
                        if (prefs.getString("driver", "").isEmpty()) {
                            prefs.edit().putString("driver", n).apply();
                            showIdle();
                            return;
                        }
                        askUserChange(n, new Runnable() {
                            @Override
                            public void run() {
                                showIdle();
                            }
                        });
                    }
                })
                .setNegativeButton("やめる", null)
                .show();
    }

    private static final String NAME_WARN = "入力した名前が名簿に見つかりません。漢字やフルネームかどうかを事務に確認してください（計測と送信はこのままできます）。";

    private boolean nameMiss() {
        String d = prefs.getString("driver", "");
        return !d.isEmpty() && d.equals(prefs.getString("nameMiss", ""));
    }

    /** 名前が名簿にあるかを裏で確かめる（名前を変えたときだけ）。 */
    private void checkName(final String name) {
        if (name.equals(prefs.getString("nameChecked", ""))) return;
        new Thread(new Runnable() {
            @Override
            public void run() {
                Boolean hit = Uploader.checkName(name);
                if (hit == null) return;
                prefs.edit().putString("nameChecked", name).putString("nameMiss", hit ? "" : name).apply();
            }
        }).start();
    }

    // ---------- 自動開始 ----------
    private void autoCard() {
        LinearLayout c = card();
        c.addView(tv("自動開始（8:00〜18:00）", 14, true, MUTED));
        vAuto = tv("", 14, false, INK);
        add(c, vAuto, 8);
        add(c, tv("車で動き出したことをスマホが検知すると、8:00〜18:00の間は自動で計測を始めます。検知には1〜2分かかるため、出発前に「運転開始」を押すほうが確実です（併用できます）。", 12, false, MUTED), 6);
        add(c, btn(AutoStart.ready(this) ? "自動開始の状態を確認する" : "許可を設定する（自動開始）", Color.WHITE, ACCENT, new View.OnClickListener() {
            @Override
            public void onClick(View x) {
                enableAuto(true);
            }
        }), 10);
        updateAuto();
    }

    private boolean autoManual = false;

    /** 自動開始は標準でオン：名前があって許可がそろっていなければ、1日1回だけ自動で許可を求める。 */
    private void maybeAutoAsk() {
        if (!"idle".equals(screen) || AutoStart.ready(this)) return;
        if (prefs.getString("driver", "").isEmpty()) return;
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                && !prefs.getBoolean("notifAsked", false)) return;
        String today = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.JAPAN).format(new java.util.Date());
        if (today.equals(prefs.getString("autoAskDay", ""))) return;
        prefs.edit().putString("autoAskDay", today).apply();
        enableAuto(false);
    }

    /** 権限の画面（アプリ情報）を開く。何度か拒否するとAndroidが許可画面を出さなくなるため。 */
    private void openAppSettings(String how) {
        android.widget.Toast.makeText(this, how, android.widget.Toast.LENGTH_LONG).show();
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS));
        }
    }

    /** 自動開始に必要な許可を順番に求める（身体活動 → 位置情報 → 位置情報を「常に許可」）。 */
    private void enableAuto(boolean manual) {
        autoManual = manual;
        // 自動で許可を求めるとき（ボタンを押していないとき）は、入力途中の名前を使わず保存済みの名前だけを使う
        String name = manual && nameEdit != null ? nameEdit.getText().toString().trim() : prefs.getString("driver", "");
        if (name.isEmpty()) name = prefs.getString("driver", "");
        if (name.isEmpty()) {
            if (msg != null) fail("先にスタッフ名を入力してください。");
            android.widget.Toast.makeText(this, "先に一番上のスタッフ名を入力してください", android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        if (!sameUser(name)) {
            askUserChange(name, new Runnable() {
                @Override
                public void run() {
                    enableAuto(autoManual);
                }
            });
            return;
        }
        prefs.edit().putString("driver", name).apply();
        checkName(name);
        if (AutoStart.ready(this)) {
            AutoStart.register(this);
            updateAuto();
            if (manual) android.widget.Toast.makeText(this, "自動開始は有効です", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        List<String> need = new ArrayList<>();
        if (!AutoStart.activityAllowed(this)) need.add(Manifest.permission.ACTIVITY_RECOGNITION);
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.ACCESS_FINE_LOCATION);
            need.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        }
        if (!need.isEmpty()) {
            requestPermissions(need.toArray(new String[0]), REQ_AUTO);
            return;
        }
        if (!AutoStart.backgroundAllowed(this)) {
            android.widget.Toast.makeText(this, "次の画面で、位置情報を「常に許可」にしてください", android.widget.Toast.LENGTH_LONG).show();
            requestPermissions(new String[]{Manifest.permission.ACCESS_BACKGROUND_LOCATION}, REQ_AUTO_BG);
            return;
        }
        AutoStart.register(this);
        updateAuto();
    }

    private void updateAuto() {
        if (vAuto == null || !"idle".equals(screen)) return;
        long at = prefs.getLong("autoAt", 0);
        String reg = prefs.getString("autoReg", "");
        vAuto.setText("状態　" + (AutoStart.ready(this) ? "有効（標準でオン）" : "許可が足りません（下のボタンを押してください）")
                + "\n身体活動の許可　" + (AutoStart.activityAllowed(this) ? "あり" : "なし")
                + "\n位置情報　" + (AutoStart.backgroundAllowed(this) ? "常に許可" : "「常に許可」になっていません")
                + "\n検知の登録　" + ("ok".equals(reg) ? "済み" : reg.isEmpty() ? "未登録" : "失敗（" + reg + "）")
                + "\n最後に車の動きを検知した日時　" + (at > 0 ? fmtDate(at) + "　" + prefs.getString("autoWhat", "") : "まだありません"));
    }

    // ---------- 通知の状態と通知テスト ----------
    private void notifCard() {
        LinearLayout c = card();
        c.addView(tv("お知らせ（通知）の状態", 14, true, MUTED));
        vNotif = tv("", 14, false, INK);
        add(c, vNotif, 8);
        add(c, tv("毎日8:30と、未使用の日の13:00にお知らせします。届かないときは、下の「通知テスト」を押して、すぐの1通と1分後の1通が届くか確かめてください。", 12, false, MUTED), 6);
        add(c, btn("通知テスト", Color.WHITE, ACCENT, new View.OnClickListener() {
            @Override
            public void onClick(View x) {
                ReminderReceiver.test(MainActivity.this);
            }
        }), 10);
        add(c, btn("通知の設定を開く", Color.WHITE, ACCENT, new View.OnClickListener() {
            @Override
            public void onClick(View x) {
                try {
                    startActivity(new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName()));
                } catch (Exception ignored) {
                }
            }
        }), 8);
        add(c, btn("電池の制限を解除する", Color.WHITE, ACCENT, new View.OnClickListener() {
            @Override
            public void onClick(View x) {
                try {
                    startActivity(new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            android.net.Uri.parse("package:" + getPackageName())));
                } catch (Exception e) {
                    try {
                        startActivity(new Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                    } catch (Exception ignored) {
                    }
                }
            }
        }), 8);
        updateNotif();
    }

    private void updateNotif() {
        if (vNotif == null || !"idle".equals(screen)) return;
        boolean on = true, batt = false;
        try {
            on = ((android.app.NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE)).areNotificationsEnabled();
            batt = ((android.os.PowerManager) getSystemService(Context.POWER_SERVICE)).isIgnoringBatteryOptimizations(getPackageName());
        } catch (Exception ignored) {
        }
        long next = prefs.getLong("remNext1", 0), fired = prefs.getLong("remFired", 0), job = prefs.getLong("jobAt", 0);
        vNotif.setText("通知の許可　" + (on ? "あり" : "なし（「通知の設定を開く」でオンにしてください）")
                + "\n時刻どおりの通知　" + (ReminderReceiver.exactAllowed(this) ? "できる" : "できない（最大10分遅れます）")
                + "\n電池の制限　" + (batt ? "なし" : "あり（「電池の制限を解除する」を押してください）")
                + "\n次の8:30のお知らせ　" + (next > 0 ? fmtDate(next) : "未予約")
                + "\n最後にお知らせを出した日時　" + (fired > 0 ? fmtDate(fired) : "まだありません")
                + "\n最後の定期確認　" + (job > 0 ? fmtDate(job) : "まだありません"));
    }

    // ---------- 電池の制限（計測が途中で止まる一番の原因）----------
    private void batteryCard() {
        boolean batt = true;
        try {
            batt = ((android.os.PowerManager) getSystemService(Context.POWER_SERVICE)).isIgnoringBatteryOptimizations(getPackageName());
        } catch (Exception ignored) {
        }
        if (batt) return;
        LinearLayout c = card();
        c.addView(tv("電池の制限を解除してください", 16, true, BAD));
        add(c, tv("このままだと、端末の省電力で計測が途中で止まったり、お知らせが遅れたりします。下のボタンを押し、表示された画面で「許可」を押してください（1回だけで済みます）。", 13, false, MUTED), 6);
        add(c, btn("電池の制限を解除する", ACCENT, Color.WHITE, new View.OnClickListener() {
            @Override
            public void onClick(View x) {
                try {
                    startActivity(new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            android.net.Uri.parse("package:" + getPackageName())));
                } catch (Exception e) {
                    try {
                        startActivity(new Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                    } catch (Exception ignored) {
                    }
                }
            }
        }), 10);
    }

    // ---------- 時刻どおりの通知の許可 ----------
    private void alarmCard() {
        alarmCard = null;
        if (ReminderReceiver.exactAllowed(this)) return;
        LinearLayout c = card();
        alarmCard = c;
        c.addView(tv("お知らせを時刻どおりに受け取る設定", 16, true, WARN));
        add(c, tv("8:30と13:00のお知らせを時刻どおりに届けるため、次の画面で「アラームとリマインダーの設定を許可」をオンにして、このアプリに戻ってください。", 13, false, MUTED), 6);
        add(c, btn("設定を開く", ACCENT, Color.WHITE, new View.OnClickListener() {
            @Override
            public void onClick(View x) {
                try {
                    startActivity(new Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                            android.net.Uri.parse("package:" + getPackageName())));
                } catch (Exception ignored) {
                }
            }
        }), 10);
    }

    // ---------- アプリ内アップデート ----------
    private void updateCard() {
        final LinearLayout c = card();
        c.setVisibility(View.GONE);
        new Thread(new Runnable() {
            @Override
            public void run() {
                final String[] v = Updater.latest();
                if (v == null || Long.parseLong(v[0]) <= Updater.currentCode(MainActivity.this)) return;
                h.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!"idle".equals(screen) || isFinishing()) return;
                        c.addView(tv("新しいバージョン " + v[1] + " があります。必ず更新してください", 16, true, BAD));
                        add(c, tv("古いバージョンの記録は参考値の扱いになり、全体の平均や月次集計に入りません。", 13, true, BAD), 6);
                        add(c, tv("「更新する」を押し、表示された画面で「更新」を押してください。記録や名前はそのまま残ります。計測していないときに更新してください。", 13, false, MUTED), 6);
                        add(c, btn("更新する", ACCENT, Color.WHITE, new View.OnClickListener() {
                            @Override
                            public void onClick(View x) {
                                Updater.start(MainActivity.this);
                            }
                        }), 10);
                        c.setVisibility(View.VISIBLE);
                    }
                });
            }
        }).start();
    }

    // ---------- 連続記録・称号と全体平均 ----------
    private void myCard() {
        JSONArray a = Uploader.mine(this);
        int n = 0;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && !"skip".equals(o.optString("status"))) n++;
        }
        long[] dates = new long[n];
        int[] scores = new int[n];
        boolean[] clean = new boolean[n];
        int k = 0;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null || "skip".equals(o.optString("status"))) continue;
            dates[k] = o.optLong("date");
            scores[k] = o.optInt("score");
            clean[k] = o.optInt("brake") + o.optInt("accel") + o.optInt("corner") == 0 && o.optInt("overSec") < Trip.OVER_STEP;
            k++;
        }
        int[] g = Game.summary(dates, scores, clean);
        LinearLayout c = card();
        c.addView(tv("あなたの記録", 14, true, MUTED));
        if (n == 0) {
            add(c, tv("まだ記録がありません。90点以上の日を3日続けると、最初の称号「ブロンズ」がもらえます。", 15, false, INK), 8);
            return;
        }
        String title = Game.title(g[0]);
        add(c, tv("90点以上　" + g[0] + "日連続" + (title.isEmpty() ? "" : "　称号「" + title + "」"), 18, true, g[0] >= 3 ? GOOD : INK), 8);
        add(c, tv(Game.next(g[0]) + "\n急操作ゼロの日　" + g[1] + "日\n自己ベスト　" + g[2] + "点", 15, false, INK), 4);
    }

    private void teamCard() {
        LinearLayout c = card();
        c.addView(tv("全体の平均", 14, true, MUTED));
        vTeam = tv(prefs.getString("teamText", "全体平均を確認しています。"), 15, false, INK);
        add(c, vTeam, 8);
        add(c, tv("表示されるのは全員の平均だけです。個人の点数は公開されません。", 12, false, MUTED), 6);
        final TextView target = vTeam;
        new Thread(new Runnable() {
            @Override
            public void run() {
                JSONObject s = Uploader.fetchStats();
                if (s == null) return;
                StringBuilder b = new StringBuilder();
                JSONObject l = s.optJSONObject("latest"), w = s.optJSONObject("week");
                int goal = s.optInt("goal", 90);
                if (l != null) b.append("直近の集計日（").append(l.optString("date")).append("）　平均 ").append(l.optInt("avg")).append("点（").append(l.optInt("n")).append("名）");
                else b.append("全体平均は集計中です（3名以上の記録がそろうと表示されます）");
                if (w != null) {
                    int avg = w.optInt("avg");
                    b.append("\n直近7日間　平均 ").append(avg).append("点（").append(w.optInt("n")).append("名）")
                            ;
                }
                JSONObject pd = s.optJSONObject("pudding");
                if (pd != null) {
                    if (pd.optBoolean("achieved")) b.append("\nお取り寄せボーナス達成ペース");
                    else if (pd.has("gap")) b.append("\nお取り寄せボーナスまで　あと").append(pd.optString("gap")).append("点（目標").append(pd.optInt("target")).append("点）");
                }
                final String text = b.toString();
                prefs.edit().putString("teamText", text).apply();
                // 全体平均が95点を超えた集計日は、お祝い画面を1回だけ出す（計測中は出さない）
                final String cDate = l != null ? l.optString("date") : "";
                final int cAvg = l != null ? l.optInt("avg") : 0;
                final boolean celebrate = cAvg > CELEBRATE_OVER && cDate.length() > 0
                        && !cDate.equals(prefs.getString("celebrated", ""));
                h.post(new Runnable() {
                    @Override
                    public void run() {
                        target.setText(text);
                        if (celebrate && !"drive".equals(screen) && !isFinishing()
                                && !cDate.equals(prefs.getString("celebrated", ""))) {
                            prefs.edit().putString("celebrated", cDate).apply();
                            Celebrate.show(MainActivity.this, cDate, cAvg);
                        }
                    }
                });
            }
        }).start();
    }

    // ---------- お取り寄せボーナス（はにわプリン）：1日1回、上にバナーで出す（A案） ----------
    private View bannerView;

    private void puddingBanner() {
        final String today = new java.text.SimpleDateFormat("yyyyMMdd", Locale.JAPAN).format(new java.util.Date());
        if (today.equals(prefs.getString("bannerDay", ""))) return;
        if (bannerView != null && bannerView.getParent() == box) return; // 表示準備中・表示中
        final LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(android.view.Gravity.CENTER_VERTICAL);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xFFFAEEDA);
        g.setCornerRadius(dp(14));
        c.setBackground(g);
        c.setPadding(dp(12), dp(10), dp(8), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(14);
        c.setVisibility(View.GONE);
        // 一番上（見出しのすぐ下）に入れる。アプリが開いたままでも翌日に戻ったときに出す
        box.addView(c, Math.min(1, box.getChildCount()), lp);
        bannerView = c;
        android.widget.ImageView pic = new android.widget.ImageView(this);
        pic.setImageResource(R.drawable.ic_pudding);
        c.addView(pic, new LinearLayout.LayoutParams(dp(52), dp(52)));
        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        tx.setPadding(dp(10), 0, dp(4), 0);
        final TextView t1 = tv("", 15, true, 0xFF633806);
        final TextView t2 = tv("", 12, false, 0xFF854F0B);
        tx.addView(t1);
        tx.addView(t2);
        c.addView(tx, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView x = tv("×", 22, false, 0xFF854F0B);
        x.setPadding(dp(10), dp(4), dp(10), dp(4));
        x.setContentDescription("閉じる");
        x.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                c.setVisibility(View.GONE);
            }
        });
        c.addView(x);
        // 自分の今月の記録（端末内）
        String ym = new java.text.SimpleDateFormat("yyyyMM", Locale.JAPAN).format(new java.util.Date());
        JSONArray a = Uploader.mine(this);
        // 集計と同じ数え方：走行1km以上の記録がある「日数」
        java.util.HashSet<String> dayset = new java.util.HashSet<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null || "skip".equals(o.optString("status")) || o.optDouble("dist") < 1000) continue;
            java.util.Date dd = new java.util.Date(o.optLong("date"));
            if (ym.equals(new java.text.SimpleDateFormat("yyyyMM", Locale.JAPAN).format(dd)))
                dayset.add(new java.text.SimpleDateFormat("yyyyMMdd", Locale.JAPAN).format(dd));
        }
        final int myN = dayset.size();
        new Thread(new Runnable() {
            @Override
            public void run() {
                JSONObject s = Uploader.fetchStats();
                final JSONObject p = s != null ? s.optJSONObject("pudding") : null;
                if (p == null) return;
                h.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || !"idle".equals(screen)) return;
                        int target = p.optInt("target", 90), need = p.optInt("need", 10);
                        JSONObject needs = p.optJSONObject("needs");
                        String myName = prefs.getString("driver", "");
                        if (needs != null && !myName.isEmpty()) {
                            java.util.Iterator<String> it = needs.keys();
                            while (it.hasNext()) {
                                String k = it.next();
                                if (myName.contains(k) || k.contains(myName)) need = needs.optInt(k, need);
                            }
                        }
                        String head;
                        if (!p.has("avg")) head = "お取り寄せボーナス　今月スタート";
                        else if (p.optBoolean("achieved")) head = "お取り寄せボーナス達成ペースです";
                        else if (p.has("gap")) head = "お取り寄せボーナスまで　あと" + p.optString("gap") + "点";
                        else head = "あと少し：全員の計測回数がそろえば達成";
                        t1.setText(head);
                        t2.setText("チーム平均 " + (p.has("avg") ? p.optString("avg") : "-") + "点／目標" + target + "点　あなた " + myN + "/" + need + "日");
                        c.setVisibility(View.VISIBLE);
                        prefs.edit().putString("bannerDay", today).apply();
                    }
                });
            }
        }).start();
    }

    private void fail(String s) {
        msg.setText(s);
        msg.setVisibility(View.VISIBLE);
    }

    private void startDrive() {
        String name = nameEdit.getText().toString().trim();
        if (name.isEmpty()) {
            fail("スタッフ名を入力してから開始してください。");
            return;
        }
        if (!sameUser(name)) {
            askUserChange(name, new Runnable() {
                @Override
                public void run() {
                    startDrive();
                }
            });
            return;
        }
        prefs.edit().putString("driver", name).apply();
        checkName(name);
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            List<String> need = new ArrayList<>();
            need.add(Manifest.permission.ACCESS_FINE_LOCATION);
            need.add(Manifest.permission.ACCESS_COARSE_LOCATION);
            if (!AutoStart.activityAllowed(this)) need.add(Manifest.permission.ACTIVITY_RECOGNITION);
            if (Build.VERSION.SDK_INT >= 33) need.add(Manifest.permission.POST_NOTIFICATIONS);
            requestPermissions(need.toArray(new String[0]), REQ);
            return;
        }
        LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        if (!lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            fail("位置情報（GPS）がオフになっています。端末の設定で位置情報をオンにしてから、もう一度押してください。");
            return;
        }
        DriveService.trip = new Trip(name, System.currentTimeMillis());
        DriveService.error = null;
        ReminderReceiver.markStarted(this);
        String warn = caution(this);
        if (warn != null) ReminderReceiver.notice(this, "気をつけること：" + warn.replace("\n", " "));
        startForegroundService(new Intent(this, DriveService.class));
        showDrive();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        if (code == REQ_NOTIF) {
            prefs.edit().putBoolean("notifAsked", true).apply();
            maybeAutoAsk();
            return;
        }
        if (code == REQ_AUTO) {
            // 1段目（身体活動・位置情報）が通ったら、続けて「常に許可」を求める
            if (AutoStart.activityAllowed(this) && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                enableAuto(autoManual);
            } else if (autoManual) {
                openAppSettings("「権限」で「身体活動」と「位置情報（常に許可）」を許可してください");
            }
            updateAuto();
            return;
        }
        if (code == REQ_AUTO_BG) {
            if (!AutoStart.backgroundAllowed(this) && autoManual) {
                openAppSettings("「権限」→「位置情報」→「常に許可」を選んでください");
            }
            AutoStart.register(this);
            updateAuto();
            return;
        }
        if (code != REQ) return;
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            startDrive();
        } else if (msg != null) {
            fail("位置情報が許可されていません。設定 → アプリ → 安全運転チェック → 権限 で、位置情報を「正確な位置情報」つきで許可してください。");
        }
    }

    /**
     * 直近の運転（2km以上の記録を新しい順に3回まで）の平均が70点未満のとき、
     * いちばん減点の大きい項目に合わせた注意文を返す。該当しなければ null。
     */
    static String caution(Context c) {
        String[] p = cautionParts(c);
        return p == null ? null : "直近" + p[0] + "回の平均は" + p[1] + "点です。特に" + p[2] + "が多くなっています。\n" + p[3];
    }

    /** 注意喚起の中身 {回数, 平均点, 多い項目, 改善のしかた}。該当しなければ null。 */
    static String[] cautionParts(Context c) {
        JSONArray a = Uploader.mine(c);
        int n = 0, sum = 0, b = 0, ac = 0, co = 0;
        double over = 0;
        for (int i = 0; i < a.length() && n < 3; i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null || "skip".equals(o.optString("status")) || o.optDouble("dist") < 2000) continue;
            n++;
            sum += o.optInt("score");
            b += o.optInt("brake");
            ac += o.optInt("accel");
            co += o.optInt("corner");
            over += o.optDouble("overSec");
        }
        if (n == 0) return null;
        int avg = Math.round(sum / (float) n);
        if (avg >= CAUTION_BELOW) return null;
        int[] pen = {b * Trip.PEN_BRAKE, ac * Trip.PEN_ACCEL, co * Trip.PEN_CORNER, (int) (over / Trip.OVER_STEP)};
        int k = 0;
        for (int i = 1; i < 4; i++) if (pen[i] > pen[k]) k = i;
        String[] what = {"急ブレーキ（" + b + "回）", "急加速（" + ac + "回）", "急ハンドル（" + co + "回）", "60km/h超過（" + Math.round(over) + "秒）"};
        String[] how = {
                "車間距離を長めにとり、信号や渋滞が見えたら早めにアクセルを戻してください。",
                "発進は「5秒かけて時速20km」を目安に、アクセルをじわっと踏んでください。",
                "カーブや右左折は手前の直線で十分に減速してください。",
                "時間に余裕を持って出発し、速度計をこまめに確認してください。"};
        return new String[]{String.valueOf(n), String.valueOf(avg), what[k], how[k]};
    }

    // ---------- 走行中 ----------
    private void showDrive() {
        screen = "drive";
        header();
        String warn = caution(this);
        if (warn != null) {
            LinearLayout wc = card();
            wc.addView(tv("今日の運転で気をつけること", 15, true, BAD));
            add(wc, tv(warn, 15, false, INK), 6);
        }
        vGps = tv("GPS 測位中", 13, false, MUTED);
        box.addView(vGps);
        LinearLayout c = card();
        ((LinearLayout.LayoutParams) c.getLayoutParams()).topMargin = dp(8);
        vSpeed = tv("0", 96, true, INK);
        vSpeed.setGravity(Gravity.CENTER);
        c.addView(vSpeed);
        TextView u = tv("km/h　基準 60", 14, false, MUTED);
        u.setGravity(Gravity.CENTER);
        c.addView(u);
        vScore = tv("現在の得点　100 点", 20, true, INK);
        add(c, vScore, 12);
        vFlash = tv("検知なし", 17, true, MUTED);
        vFlash.setGravity(Gravity.CENTER);
        vFlash.setPadding(dp(8), dp(10), dp(8), dp(10));
        LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fl.bottomMargin = dp(14);
        box.addView(vFlash, fl);
        LinearLayout d = card();
        vCounts = tv("", 16, false, INK);
        d.addView(vCounts);
        vStats = tv("", 15, false, MUTED);
        add(d, vStats, 8);
        box.addView(btn("運転終了", BAD, Color.WHITE, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stopDrive();
            }
        }));
        h.removeCallbacks(tick);
        h.post(tick);
        Trip cur = DriveService.trip;
        if (cur != null && prefs.getLong("warnFor", 0) != cur.startWall) showWarn(cur.startWall);
    }

    /**
     * 危険運転のスタッフ向けの全面赤の注意画面（A案）。「確認しました」を押すまで閉じられない。
     * 1回の計測につき1回だけ出す（自動開始のあとにアプリを開いたときも出る）。
     */
    private void showWarn(final long tripStart) {
        String[] p = cautionParts(this);
        if (p == null || isFinishing()) return;
        try {
            final android.app.Dialog d = new android.app.Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
            d.setCancelable(false);
            LinearLayout v = new LinearLayout(this);
            v.setOrientation(LinearLayout.VERTICAL);
            v.setBackgroundColor(BAD);
            int pad = dp(24);
            v.setPadding(pad, dp(40), pad, pad);
            TextView icon = tv("⚠", 64, false, Color.WHITE);
            icon.setGravity(Gravity.CENTER);
            v.addView(icon);
            TextView title = tv("運転に注意", 30, true, Color.WHITE);
            title.setGravity(Gravity.CENTER);
            v.addView(title);
            TextView avg = tv("直近" + p[0] + "回の平均　" + p[1] + "点", 20, true, Color.WHITE);
            avg.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            al.topMargin = dp(12);
            v.addView(avg, al);
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable g = new GradientDrawable();
            g.setColor(0x2EFFFFFF);
            g.setCornerRadius(dp(14));
            box.setBackground(g);
            box.setPadding(dp(16), dp(16), dp(16), dp(16));
            box.addView(tv(p[2] + "が多くなっています", 18, true, Color.WHITE));
            TextView how = tv(p[3], 17, false, Color.WHITE);
            LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            hl.topMargin = dp(8);
            box.addView(how, hl);
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bl.topMargin = dp(24);
            v.addView(box, bl);
            View space = new View(this);
            v.addView(space, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            Button ok = btn("確認しました", Color.WHITE, BAD, new View.OnClickListener() {
                @Override
                public void onClick(View x) {
                    prefs.edit().putLong("warnFor", tripStart).apply();
                    try {
                        d.dismiss();
                    } catch (Exception ignored) {
                    }
                }
            });
            v.addView(ok, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            ScrollView sv = new ScrollView(this);
            sv.setFillViewport(true);
            sv.setBackgroundColor(BAD);
            sv.addView(v, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            d.setContentView(sv);
            d.show();
        } catch (Exception ignored) {
        }
    }

    private void updateDrive() {
        Trip t = DriveService.trip;
        if (t == null || (DriveService.error != null && !DriveService.running)) {
            DriveService.trip = null;
            showIdle();
            return;
        }
        long now = SystemClock.elapsedRealtime();
        int brake, accel, corner, score;
        double kmh, dist, max, over;
        boolean isOver;
        String flash;
        long flashUntil, start;
        float acc;
        synchronized (t) {
            brake = t.brake; accel = t.accel; corner = t.corner; score = t.score();
            kmh = t.curKmh; dist = t.dist; max = t.max; over = t.overSec; isOver = t.over;
            flash = t.flash; flashUntil = t.flashUntil; start = t.startT; acc = t.accuracy;
        }
        vSpeed.setText(String.valueOf(Math.round(kmh)));
        vSpeed.setTextColor(isOver ? BAD : INK);
        vScore.setText("現在の得点　" + score + " 点");
        if (now < flashUntil) {
            vFlash.setText(flash);
            vFlash.setTextColor(Color.WHITE);
            vFlash.setBackgroundColor(BAD);
        } else if (isOver) {
            vFlash.setText("速度超過です");
            vFlash.setTextColor(Color.WHITE);
            vFlash.setBackgroundColor(BAD);
        } else {
            vFlash.setText("検知なし");
            vFlash.setTextColor(MUTED);
            vFlash.setBackgroundColor(Color.TRANSPARENT);
        }
        vCounts.setText("急ブレーキ " + brake + "　急加速 " + accel + "　急ハンドル " + corner + "　超過 " + Math.round(over) + "秒");
        long sec = (System.currentTimeMillis() - t.startWall) / 1000;
        vStats.setText("距離 " + String.format(Locale.US, "%.1f", dist / 1000) + "km　時間 " + fmtTime(sec) + "　最高 " + Math.round(max * 3.6) + "km/h");
        if (start < 0) {
            vGps.setText(acc > 50 ? "GPS 精度低下（空の見える場所で改善します）" : "GPS 測位中");
            vGps.setTextColor(WARN);
        } else if (acc > 50) {
            vGps.setText("GPS 精度低下");
            vGps.setTextColor(WARN);
        } else {
            vGps.setText("GPS 良好 ±" + Math.round(acc) + "m");
            vGps.setTextColor(GOOD);
        }
    }

    private void stopDrive() {
        Trip t = DriveService.trip;
        stopService(new Intent(this, DriveService.class));
        DriveService.trip = null;
        DriveService.clearSaved(this);
        h.removeCallbacks(tick);
        if (t == null) {
            showIdle();
            return;
        }
        JSONObject r = DriveService.buildResult(t);
        Uploader.add(this, r);
        lastResult = r;
        showResult(r);
        trySend();
    }

    // ---------- 結果 ----------
    private void showResult(JSONObject r) {
        screen = "result";
        header();
        int score = r.optInt("score");
        int col = score >= 80 ? GOOD : score >= 60 ? WARN : BAD;
        LinearLayout c = card();
        c.addView(tv("今回の結果", 14, true, MUTED));
        TextView s = tv(String.valueOf(score), 80, true, col);
        s.setGravity(Gravity.CENTER);
        c.addView(s);
        TextView rk = tv(Trip.rank(score) + "　" + Trip.rankText(score), 16, true, col);
        rk.setGravity(Gravity.CENTER);
        c.addView(rk);
        List<String[]> tips = Trip.tips(r.optInt("brake"), r.optInt("accel"), r.optInt("corner"), r.optDouble("overSec"));
        String sum = r.optDouble("dist") < 500 ? "走行距離が短いため、今回の点数は参考値です。"
                : tips.isEmpty() ? "急な操作も速度超過もありませんでした。この運転を続けてください。"
                : "次回は下の" + tips.size() + "点を意識すると点数が上がります。";
        add(c, tv(sum, 15, false, INK), 12);
        if (nameMiss()) add(c, tv(NAME_WARN, 14, true, WARN), 8);

        if (!tips.isEmpty()) {
            LinearLayout tc = card();
            tc.addView(tv("今回の改善点", 14, true, MUTED));
            for (String[] x : tips) {
                add(tc, tv(x[0], 16, true, WARN), 12);
                add(tc, tv(x[1], 15, false, INK), 2);
            }
        }

        myCard();
        teamCard();

        LinearLayout d = card();
        long dur = r.optLong("dur");
        double dist = r.optDouble("dist");
        d.addView(tv("日時　" + fmtDate(r.optLong("date"))
                + "\n運転者　" + r.optString("driver")
                + "\n走行距離　" + String.format(Locale.US, "%.1f", dist / 1000) + " km"
                + "\n走行時間　" + fmtTime(dur)
                + "\n平均速度　" + (dur > 0 ? Math.round(dist / dur * 3.6) : 0) + " km/h"
                + "\n最高速度　" + r.optInt("max") + " km/h"
                + "\n急ブレーキ　" + r.optInt("brake") + " 回"
                + "\n急加速　" + r.optInt("accel") + " 回"
                + "\n急ハンドル　" + r.optInt("corner") + " 回"
                + "\n60km/h超過　" + r.optInt("overSec") + " 秒", 15, false, INK));

        vSend = tv("", 14, false, MUTED);
        box.addView(vSend);
        resend = btn("再送信", Color.WHITE, ACCENT, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                trySend();
            }
        });
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rl.topMargin = dp(8);
        box.addView(resend, rl);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bl.topMargin = dp(12);
        box.addView(btn("最初の画面に戻る", ACCENT, Color.WHITE, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showIdle();
            }
        }), bl);
        updateSend();
    }

    private void trySend() {
        Uploader.sendPending(this, new Runnable() {
            @Override
            public void run() {
                h.post(new Runnable() {
                    @Override
                    public void run() {
                        updateSend();
                    }
                });
            }
        });
        updateSend();
        for (int d : new int[]{4000, 12000, 35000}) {
            h.postDelayed(new Runnable() {
                @Override
                public void run() {
                    updateSend();
                }
            }, d);
        }
    }

    private void updateSend() {
        if (!"result".equals(screen) || lastResult == null || vSend == null) return;
        String st = Uploader.status(this, lastResult.optString("id"));
        boolean again = false;
        String s;
        if ("sent".equals(st)) s = "結果を送信しました。18:15に管理者へ届きます。";
        else if ("skip".equals(st)) s = "走行距離が100m未満のため送信しません。";
        else if (Uploader.isSending()) s = "結果を送信中です。";
        else {
            s = "送信できませんでした。電波の良い場所で「再送信」を押してください（次にアプリを開いたときも自動で再送します）。";
            again = true;
        }
        vSend.setText(s);
        resend.setVisibility(again ? View.VISIBLE : View.GONE);
    }
}
