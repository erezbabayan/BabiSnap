package com.babisnap.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.*;

import com.google.android.gms.auth.GoogleAuthUtil;

import org.json.JSONObject;

/** 2.4 Settings (הגדרות), Hebrew RTL: connections, permissions, preferences, privacy, delete-all.
 *  A green ✓ is shown only when something is really connected / granted; otherwise one action button. */
public class MainActivity extends Activity {
    static final int REQ_AUTH = 10, REQ_MIC = 11, REQ_CONTACTS = 12, REQ_CALENDAR = 13, REQ_NOTIF = 14, REQ_CALL = 15, REQ_AUTH_LIST = 16;
    private static final int PURPLE = 0xFF2A1B7A, PURPLE_DARK = 0xFF1E1458, BG = 0xFFF6F5FA, GREEN = 0xFF1A8A4A,
        MUTED = 0xFF7A7888, SECTION = 0xFF6A5FA8, RED = 0xFFB3261E, DIVIDER = 0xFFEEECF5, ICON_BG = 0xFFEFEDF8, ICON_BG_Y = 0xFFFFF1C4;
    private boolean ignoreCallToggle;
    private boolean askMic;
    private LinearLayout content;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        UndoDraft.recover(getApplicationContext()); // enqueue any 5s undo draft orphaned by process death
        WidgetSize.forgetOldPref(Core.prefs(this));
        RecordLaunch.forgetOldPref(Core.prefs(this));
        SnapHeartbeat.onAppOpen(this); // registry: at most once a day, or when the version changed
        TagSync.maybeFetch(this, false); // background, throttled to 12 h
        MicWidget.refreshAll(this); // large + small widget: same recording-only tap target
        UpdateCheck.maybeCheck(this); // GitHub latest release, at most once a day; dialog only if newer
        setTitle("הגדרות");
        getWindow().setStatusBarColor(PURPLE_DARK);
        if (getActionBar() != null) {
            getActionBar().setBackgroundDrawable(new ColorDrawable(PURPLE));
            getActionBar().setDisplayShowHomeEnabled(true);
            Drawable logo = getDrawable(R.drawable.widget_logo);
            int in = dp(4);
            getActionBar().setIcon(new android.graphics.drawable.InsetDrawable(logo, in, in, dp(10), in));
        }
        askMic = getIntent() != null && getIntent().getBooleanExtra(RecordLaunch.EXTRA_ASK_MIC, false);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL); content.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        content.setPadding(dp(14), dp(12), dp(14), dp(24));
        ScrollView sv = new ScrollView(this); sv.setBackgroundColor(BG); sv.addView(content); setContentView(sv);
    }

    @Override protected void onResume() {
        super.onResume();
        if (content == null) return;
        render(); // permissions may have changed in App info
        if (askMic) {
            askMic = false;
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                if (isBlocked(this, Manifest.permission.RECORD_AUDIO)) {
                    Toast.makeText(this, "הרשאות ← מיקרופון ← אפשר", Toast.LENGTH_LONG).show();
                    openAppInfo();
                } else requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
                return; // do not cover the mic prompt with «מה חדש»
            }
        }
        if (maybeAskCallOnce()) return; // system CALL_PHONE dialog first
        // After the settings layout has settled, and never during recording / pairing.
        content.post(() -> WhatsNew.maybeShow(this));
    }

    /**
     * «אישור לבצע שיחות» is on by default, so Settings shows the system CALL_PHONE prompt once.
     * Never from the call card. A denial goes through the existing REQ_CALL result: the toggle is saved off.
     * @return true if the system CALL_PHONE prompt was launched.
     */
    private boolean maybeAskCallOnce() {
        boolean granted = checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED;
        boolean asked = Core.prefs(this).getBoolean(CallDial.PREF_ASKED, false);
        if (!CallDial.askOnce(CallDial.directPref(Core.prefs(this)), granted, asked,
                isBlocked(this, Manifest.permission.CALL_PHONE))) return false;
        Core.prefs(this).edit().putBoolean(CallDial.PREF_ASKED, true).apply();
        requestPermissions(new String[]{Manifest.permission.CALL_PHONE}, REQ_CALL);
        return true;
    }

    private void render() {
        GCalStore.migrateLegacyDevice(this); // once: the old «יעד לפגישות = יומן המכשיר» becomes the default of «יומנים»
        content.removeAllViews();
        content.addView(recordButton());

        // ---- חיבורים ----
        section("חיבורים");
        LinearLayout conn = card();
        String email = Core.prefs(this).getString("email", null);
        if (email != null) markRow(conn, DestIcon.Dest.CALENDAR, "יומן Google", "Google יומן", ok("מחובר ✓", " · \u2066" + email + "\u2069"), link("התנתק", false, v -> signOut()));
        else markRow(conn, DestIcon.Dest.CALENDAR, "יומן Google", "Google יומן", plain("לשמירת פגישות"), pill("התחבר", v -> signIn()));
        renderDeviceCalendar(conn);
        // «יומנים» also without Google when the phone calendar is connected (phone calendars only)
        if (GCalLogic.FEATURE_AVAILABLE && (email != null || DeviceCalendar.connected(this))) renderGoogleCalendars(conn);
        boolean btk = BabiTk.hasToken(this);
        if (btk) markRow(conn, DestIcon.Dest.TASK, "BabiTk", "BabiTk · מחברת", ok("מחובר ✓", " · משימות והערות"), link("נתק", false, v -> { BabiTk.disconnect(this);
            Toast.makeText(this, "נותק – הטוקן נמחק מהמכשיר", Toast.LENGTH_SHORT).show(); render(); }));
        else markRow(conn, DestIcon.Dest.TASK, "BabiTk", "BabiTk · מחברת", plain(BabiTk.needsRepair(this) ? BabiTk.NOT_CONNECTED : "משימות והערות"), pill("חבר", v -> openBabiTk()));
        if (BabiTk.showDiagnostics(this)) {
            int pending = BabiTk.pending(this), failed = BabiTk.failed(this);
            String t = pending > 0 ? pending + " ממתינים לשליחה" : failed > 0 ? failed + " פריטים נדחו" : "בעיה בשליחה";
            String err = Core.prefs(this).getString("babitk_last_error", null);
            row(conn, "⚠️", true, t, plain(err == null || "אין".equals(err) ? "בדיקה ושליחה חוזרת" : err), link("פרטים", false, v -> openBabiTk()));
        }
        if (CalQueue.showDiagnostics(this)) {
            String err = CalQueue.lastError(this);
            row(conn, "📅", true, CalQueue.statusTitle(this),
                plain(err == null || "אין".equals(err) ? "שמירת פגישות ליומן" : err),
                link("נסה שוב", false, v -> { CalQueue.kickAll(this); Toast.makeText(this, "שולח שוב ליומן…", Toast.LENGTH_SHORT).show(); render(); }));
        }
        boolean waOn = Core.whatsAppEnabled(this);
        Switch wa = new Switch(this);
        wa.setChecked(waOn);
        wa.setContentDescription("שליחה לוואטסאפ");
        wa.setOnCheckedChangeListener((s, on) -> {
            Core.prefs(this).edit().putBoolean(WhatsAppLogic.PREF_ENABLED, on).apply();
            render();
        });
        markRow(conn, DestIcon.Dest.WHATSAPP, "וואטסאפ", "שליחה לוואטסאפ", plain("פועל כברירת מחדל, אפשר לכבות. השם נלקח מאנשי הקשר"), wa);
        if (waOn) {
            WhatsAppLogic.Mode mode = Core.whatsAppMode(this);
            row(conn, "📤", false, "מה נשלח לוואטסאפ", plain(WhatsAppLogic.modeHint(mode)),
                link(WhatsAppLogic.modeLabel(mode) + " ▾", false, v -> pickWhatsAppMode()));
        }
        boolean callGranted = checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED;
        boolean callPref = CallDial.directPref(Core.prefs(this));
        Switch callSw = new Switch(this);
        callSw.setChecked(CallDial.effective(callPref, callGranted));
        callSw.setContentDescription(CallDial.TOGGLE_TITLE);
        callSw.setMinHeight(dp(48));
        callSw.setMinimumHeight(dp(48));
        callSw.setOnCheckedChangeListener(this::onCallToggle);
        markRow(conn, DestIcon.Dest.CALL, CallDial.TOGGLE_TITLE, CallDial.TOGGLE_TITLE,
            plain(CallDial.TOGGLE_HINT), callSw);
        TextView defNote = new TextView(this);
        String defLabel = "ברירת מחדל:";
        String defBody = " הפגישות נכתבות ליומן הראשי, והשליחה לוואטסאפ והשיחות פועלות אוטומטית. אפשר לשנות בכל שורה.";
        SpannableString defText = new SpannableString(defLabel + defBody);
        defText.setSpan(new StyleSpan(Typeface.BOLD), 0, defLabel.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        defNote.setText(defText);
        defNote.setTextSize(12.5f); defNote.setTextColor(MUTED);
        defNote.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        defNote.setPadding(dp(14), dp(4), dp(14), dp(12));
        conn.addView(defNote);
        if (SnapClient.configured() && SnapRegistry.validEmail(email)) {
            TextView notice = new TextView(this);
            notice.setText(R.string.snap_registry_notice);
            notice.setTextSize(12.5f); notice.setTextColor(MUTED);
            notice.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
            notice.setPadding(dp(14), dp(4), dp(14), dp(12));
            conn.addView(notice);
        }

        // ---- הרשאות ----
        section("הרשאות");
        LinearLayout perms = card();
        permRow(perms, "🎙", "מיקרופון", null, Manifest.permission.RECORD_AUDIO, REQ_MIC);
        permRow(perms, "👥", "אנשי קשר", "להזמנות, לשיחה ולוואטסאפ", Manifest.permission.READ_CONTACTS, REQ_CONTACTS);
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            permRow(perms, "🔔", "התראות", "כששמירה ליומן נכשלת", Manifest.permission.POST_NOTIFICATIONS, REQ_NOTIF);
        }

        // ---- העדפות ----
        section("העדפות");
        LinearLayout prefs = card();
        TextView dur = link(SettingsLogic.durationLabel(Core.defaultDuration(this)) + " ▾", false, v -> pickDuration());
        row(prefs, "⏱", false, "משך פגישה", null, dur);
        Switch inv = new Switch(this);
        inv.setChecked(Core.sendInvites(this));
        inv.setContentDescription("שליחת הזמנות");
        inv.setOnCheckedChangeListener((s, on) -> Core.prefs(this).edit().putBoolean("send_invites", on).apply());
        row(prefs, "✉️", false, "שליחת הזמנות", plain("כשמזכירים איש קשר בפגישה"), inv);
        row(prefs, "➕", true, "כפתור במסך הבית", null, link("הוסף", false, v -> addWidget()));
        TextView side = new TextView(this);
        SpannableString sideText = new SpannableString(RecordLaunch.HINT);
        int sideNl = RecordLaunch.HINT.indexOf('\n');
        if (sideNl > 0) sideText.setSpan(new StyleSpan(Typeface.BOLD), 0, sideNl, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        side.setText(sideText);
        side.setTextSize(12.5f); side.setTextColor(MUTED);
        side.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        side.setPadding(dp(14), 0, dp(14), dp(12));
        prefs.addView(side);

        footer();
        if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) debugParserTest(); // debug builds only
    }

    // ================= actions =================

    private void openBabiTk() { startActivity(new Intent(this, BabiTkSettingsActivity.class)); }

    /**
     * «יומן המכשיר»: connect / disconnect only. Connecting gives the calendar permission; the phone calendars then appear in «יומנים»,
     * where the default and the short names are chosen. No calendar is picked here any more.
     */
    private void renderDeviceCalendar(LinearLayout conn) {
        boolean perm = DeviceCalendar.hasPermission(this);
        if (perm) Core.prefs(this).edit()
            .remove(blockedKey(Manifest.permission.READ_CALENDAR))
            .remove(blockedKey(Manifest.permission.WRITE_CALENDAR)).apply();
        boolean blocked = !perm && (isBlocked(this, Manifest.permission.READ_CALENDAR) || isBlocked(this, Manifest.permission.WRITE_CALENDAR));
        if (DeviceCalendar.connected(this)) {
            markRow(conn, DestIcon.Dest.CALENDAR, "יומן המכשיר", "יומן המכשיר", ok("מחובר ✓", " · יומני הטלפון מופיעים ב״יומנים״"), link("נתק", false, v -> disconnectDeviceCalendar()));
        } else if (blocked) {
            markRow(conn, DestIcon.Dest.CALENDAR, "יומן המכשיר", "יומן המכשיר", plain("נחסם – אפשר לאשר בהגדרות המערכת"), pill("אשר", v -> {
                Toast.makeText(this, "הרשאות ← יומן ← אפשר", Toast.LENGTH_LONG).show(); openAppInfo();
            }));
        } else {
            markRow(conn, DestIcon.Dest.CALENDAR, "יומן המכשיר", "יומן המכשיר", plain("לשמירה ביומן שבטלפון"), pill("חבר", v -> connectDeviceCalendar()));
        }
    }

    private void connectDeviceCalendar() {
        if (DeviceCalendar.hasPermission(this)) { deviceCalendarConnected(); return; }
        if (isBlocked(this, Manifest.permission.READ_CALENDAR) || isBlocked(this, Manifest.permission.WRITE_CALENDAR)) {
            Toast.makeText(this, "הרשאות ← יומן ← אפשר", Toast.LENGTH_LONG).show();
            openAppInfo();
            return;
        }
        rtl(new AlertDialog.Builder(this).setTitle("יומן המכשיר")
            .setMessage("BabiSnap יבקש גישה ליומנים בטלפון כדי לשמור פגישות ביומן שתבחרו, כולל יומן שמסונכרן לטלפון. הגישה מקומית: לא נשלחות הקלטות, תמלילים או תוכן יומן לשרת.")
            .setPositiveButton("המשך", (x, w) -> requestPermissions(new String[]{
                Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR}, REQ_CALENDAR))
            .setNegativeButton("ביטול", null).show());
    }

    /** Permission is there: the phone calendars join «יומנים». Without Google the list opens at once, to choose the default phone calendar. */
    private void deviceCalendarConnected() {
        Core.prefs(this).edit().putBoolean(DeviceCalendar.PREF_ON, true).apply();
        render();
        if (Core.prefs(this).getString("email", null) == null) { openCalendars(); return; }
        Toast.makeText(this, "יומן המכשיר חובר. יומני הטלפון מופיעים עכשיו ב״יומנים״.", Toast.LENGTH_LONG).show();
    }

    /** Disconnect: phone calendars leave «יומנים»; a phone default goes back to Google «ראשי»; queued items go to Google. Picks are kept. */
    private void disconnectDeviceCalendar() {
        boolean hadPhoneDefault = GCalLogic.isDevice(GCalStore.defaultId(this));
        Core.prefs(this).edit().putBoolean(DeviceCalendar.PREF_ON, false).apply();
        if (hadPhoneDefault) GCalStore.defaultToPrimary(this);
        Toast.makeText(this, GCalLogic.disconnectNotice(hadPhoneDefault), Toast.LENGTH_LONG).show();
        render();
    }

    /** One row under «Google יומן»: «יומנים · ראשי +N ▾». Untouched = «ראשי», exactly the old behaviour. */
    private void renderGoogleCalendars(LinearLayout conn) {
        String txt = GCalLogic.PRIMARY_LABEL;
        if (GCalStore.active(this)) txt = GCalLogic.rowSummary(GCalStore.enabled(this), GCalStore.defaultCal(this));
        LinearLayout act = new LinearLayout(this);
        act.setOrientation(LinearLayout.HORIZONTAL); act.setLayoutDirection(View.LAYOUT_DIRECTION_RTL); act.setGravity(Gravity.CENTER_VERTICAL);
        TextView info = link("ⓘ", false, v -> showCalendarsInfo());
        info.setContentDescription("הסבר על יומנים");
        act.addView(info);
        TextView summary = link(txt + " ▾", false, v -> openCalendars());
        summary.setMaxLines(1); summary.setEllipsize(android.text.TextUtils.TruncateAt.START); // keep the «▾» if it has to shorten
        act.addView(summary, new LinearLayout.LayoutParams(0, -2, 1f));
        markRow(conn, DestIcon.Dest.CALENDAR, "יומנים", "יומנים", null, act, true);
    }

    /** «ⓘ» next to «יומנים»: a short explanation, hidden until tapped. */
    private void showCalendarsInfo() {
        rtl(new AlertDialog.Builder(this).setTitle("איך עובדים היומנים")
            .setMessage(GCalLogic.INFO_TEXT)
            .setPositiveButton("הבנתי", null).show());
    }

    /**
     * Opens the list of writable Google calendars. Re-consent for the read-only calendar-list scope happens HERE, on tap,
     * never at app start or while recording. Any failure leaves everything as it was (meetings keep going to the primary calendar).
     */
    private void openCalendars() {
        if (Core.prefs(this).getString("email", null) == null) { openPhoneCalendars(); return; } // no Google: phone calendars only
        com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(this).authorize(Core.authRequestWithList())
            .addOnSuccessListener(res -> {
                if (res.hasResolution()) {
                    try { startIntentSenderForResult(res.getPendingIntent().getIntentSender(), REQ_AUTH_LIST, null, 0, 0, 0, null); }
                    catch (Exception e) { calendarsUnavailable(); }
                } else loadCalendars(res.getAccessToken());
            })
            .addOnFailureListener(e -> calendarsUnavailable());
    }

    /** «יומנים» without a Google account: only the phone calendars (nothing is fetched, no Google scope is asked). */
    private void openPhoneCalendars() {
        java.util.List<GCalLogic.Cal> phone = new java.util.ArrayList<>();
        try {
            GCalStore.PhoneCals pc = GCalStore.readPhone(this);
            GCalStore.saveDeviceList(this, pc.pickable);
            phone.addAll(pc.pickable);
        } catch (Exception e) {
            Toast.makeText(this, "לא ניתן לקרוא את יומני הטלפון", Toast.LENGTH_LONG).show();
            return;
        }
        if (phone.isEmpty()) {
            showNoPhoneCalendarDialog(); // stays on screen (unlike a Toast) and explains how to sync Outlook
            return;
        }
        showCalendarsDialog(phone, new java.util.ArrayList<>(), true);
    }

    private void loadCalendars(String token) {
        new Thread(() -> {
            java.util.List<GCalLogic.Cal> list = Core.fetchCalendars(token);
            runOnUiThread(() -> {
                if (isFinishing()) return;
                if (list == null || list.isEmpty()) { calendarsUnavailable(); return; }
                GCalStore.saveList(this, list);
                // phone calendars join the same list; same-Google-account ones are shown grey and never written
                java.util.List<GCalLogic.Cal> merged = new java.util.ArrayList<>(list);
                java.util.List<String> sameAsGoogle = new java.util.ArrayList<>();
                boolean phoneOk = DeviceCalendar.connected(this);
                if (phoneOk) {
                    try {
                        GCalStore.PhoneCals pc = GCalStore.readPhone(this);
                        GCalStore.saveDeviceList(this, pc.pickable);
                        merged.addAll(pc.pickable);
                        sameAsGoogle.addAll(pc.sameAsGoogle);
                    } catch (Exception e) { phoneOk = false; }
                }
                showCalendarsDialog(merged, sameAsGoogle, phoneOk);
            });
        }, "gcal-list").start();
    }

    private void calendarsUnavailable() {
        Toast.makeText(this, "לא ניתן לטעון את רשימת היומנים. הפגישות ממשיכות ליומן הראשי.", Toast.LENGTH_LONG).show();
    }

    /** Checkbox = «זמין להקלטות», round button = default calendar, long-press a name = short name for speech. Changes save at once. */
    private void showCalendarsDialog(java.util.List<GCalLogic.Cal> fresh, java.util.List<String> sameAsGoogle, boolean phoneOk) {
        final java.util.Map<String, String> aliases = GCalLogic.parseAliases(Core.prefs(this).getString(GCalStore.P_ALIAS, null));
        final java.util.Set<String> checked = new java.util.HashSet<>();
        final String[] def = {GCalLogic.PRIMARY};
        if (Core.prefs(this).getBoolean(GCalStore.P_ON, false)) { checked.addAll(GCalStore.checked(this)); def[0] = GCalStore.defaultId(this); }
        def[0] = GCalLogic.initialDefault(fresh, def[0]);   // phone-only list (no Google): the first phone calendar
        checked.add(def[0]);
        if (checked.size() == 1 && GCalLogic.hasPrimary(fresh)) checked.add(GCalLogic.PRIMARY);
        final boolean googleList = GCalLogic.hasPrimary(fresh);
        if (!googleList && (!Core.prefs(this).getBoolean(GCalStore.P_ON, false) || !def[0].equals(GCalStore.defaultId(this)))) GCalStore.saveChoice(this, checked, def[0], aliases); // phone-only: the default is saved at once

        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL); box.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        ScrollView sv = new ScrollView(this); sv.addView(box);
        final Runnable[] redraw = new Runnable[1];
        redraw[0] = () -> {
            box.removeAllViews();
            TextView hint = new TextView(this);
            hint.setText("סמנו יומנים שזמינים להקלטות. העיגול = ברירת מחדל. לחיצה ארוכה על שם = שם קצר לדיבור.");
            hint.setTextSize(12.5f); hint.setTextColor(MUTED); hint.setPadding(0, 0, 0, dp(6));
            box.addView(hint);
            TextView how = new TextView(this);
            String howLabel = "איך מפנים ליומן:";
            String howBody = " אומרים \"ביומן\" ואת שם היומן, למשל \"פגישה ביומן משפחה מחר בעשר\". בלי שם הפגישה נכתבת ליומן ברירת המחדל.";
            String outlookLabel = OUTLOOK_SHORT_LABEL;
            String outlookBody = OUTLOOK_SHORT_BODY;
            SpannableString howText = new SpannableString(howLabel + howBody + "\n" + outlookLabel + outlookBody);
            howText.setSpan(new StyleSpan(Typeface.BOLD), 0, howLabel.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            howText.setSpan(new ForegroundColorSpan(0xFF1B1F55), 0, howLabel.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            int outlookStart = howLabel.length() + howBody.length() + 1;
            howText.setSpan(new StyleSpan(Typeface.BOLD), outlookStart, outlookStart + outlookLabel.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            howText.setSpan(new ForegroundColorSpan(0xFF1B1F55), outlookStart, outlookStart + outlookLabel.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            how.setText(howText);
            how.setTextSize(12.5f);
            how.setTextColor(0xFF2F3470);
            how.setLineSpacing(0, 1.15f);
            how.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
            how.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
            how.setBackground(round(0xFFEEF0FB, dp(8)));
            how.setPadding(dp(10), dp(8), dp(10), dp(8));
            LinearLayout.LayoutParams howLp = new LinearLayout.LayoutParams(-1, -2);
            howLp.bottomMargin = dp(8);
            box.addView(how, howLp);
            for (final GCalLogic.Cal base : GCalLogic.withAliases(fresh, aliases)) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL); row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
                row.setGravity(Gravity.CENTER_VERTICAL); row.setMinimumHeight(dp(48));
                CheckBox cb = new CheckBox(this);
                cb.setText(calendarRowText(base));
                cb.setTextSize(15.5f); cb.setChecked(checked.contains(base.id)); cb.setMinHeight(dp(48));
                cb.setOnCheckedChangeListener((b, on) -> {
                    if (on) checked.add(base.id);
                    else {
                        if (base.id.equals(def[0])) { b.setChecked(true); return; } // the default stays available
                        checked.remove(base.id);
                    }
                    GCalStore.saveChoice(this, checked, def[0], aliases);
                });
                cb.setOnLongClickListener(v -> { editAlias(base, aliases, checked, def, redraw[0]); return true; });
                row.addView(cb, new LinearLayout.LayoutParams(0, -2, 1f));
                RadioButton rb = new RadioButton(this);
                rb.setChecked(base.id.equals(def[0]));
                rb.setContentDescription("ברירת מחדל: " + base.label());
                rb.setMinWidth(dp(48)); rb.setMinHeight(dp(48));
                rb.setOnClickListener(v -> {
                    def[0] = base.id; checked.add(base.id);
                    GCalStore.saveChoice(this, checked, def[0], aliases);
                    redraw[0].run();
                });
                row.addView(rb, new LinearLayout.LayoutParams(-2, -2));
                box.addView(row);
            }
            for (String dup : sameAsGoogle) {
                CheckBox cb = new CheckBox(this);
                cb.setText("\u2068" + dup + "\u2069 · " + GCalLogic.SAME_AS_GOOGLE_TAG);
                cb.setTextSize(15.5f); cb.setEnabled(false); cb.setChecked(false); cb.setMinHeight(dp(48));
                cb.setTextColor(MUTED);
                box.addView(cb, new LinearLayout.LayoutParams(-1, -2));
            }
            if (!phoneOk) {
                TextView ph = new TextView(this);
                ph.setText("כדי לראות כאן גם יומנים מהטלפון, חברו את «יומן המכשיר» בהגדרות.");
                ph.setTextSize(12.5f); ph.setTextColor(MUTED); ph.setPadding(0, dp(6), 0, dp(6));
                ph.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
                box.addView(ph);
            }
        };
        redraw[0].run();
        AlertDialog.Builder dlg = new AlertDialog.Builder(this).setTitle("יומנים")
            .setView(sv)
            .setPositiveButton("סגור", null);
        if (googleList) dlg.setNeutralButton("חזרה ליומן הראשי", (d, w) -> {
                GCalStore.resetToPrimary(this);
                Toast.makeText(this, "חזרנו ליומן הראשי. הפגישות נכתבות ליומן הראשי בלבד.", Toast.LENGTH_LONG).show();
                render();
            });
        rtl(dlg.setOnDismissListener(d -> render()).show());
    }

    // ---- Outlook sync explanation (short, approved text) ----
    static final String OUTLOOK_SYNC_LABEL = "איך מסנכרנים יומן Outlook:";
    static final String OUTLOOK_SYNC_BODY = " ב־Outlook ← הגדרות ← החשבון ← הדליקו «סנכרון יומנים», וחזרו לכאן.";
    static final String OUTLOOK_SHORT_LABEL = "ליומן Outlook:";
    static final String OUTLOOK_SHORT_BODY = " הפעילו «סנכרון יומנים» בהגדרות Outlook וחברו «יומן המכשיר».";

    /** Light-blue rounded info box, same style as the «איך מפנים ליומן» box in «יומנים». */
    private TextView outlookSyncBox() {
        TextView box = new TextView(this);
        SpannableString t = new SpannableString(OUTLOOK_SYNC_LABEL + OUTLOOK_SYNC_BODY);
        t.setSpan(new StyleSpan(Typeface.BOLD), 0, OUTLOOK_SYNC_LABEL.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        t.setSpan(new ForegroundColorSpan(0xFF1B1F55), 0, OUTLOOK_SYNC_LABEL.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        box.setText(t);
        box.setTextSize(12.5f);
        box.setTextColor(0xFF2F3470);
        box.setLineSpacing(0, 1.15f);
        box.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        box.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        box.setBackground(round(0xFFEEF0FB, dp(8)));
        box.setPadding(dp(10), dp(8), dp(10), dp(8));
        return box;
    }

    /** No writable phone calendar (e.g. Outlook calendar sync is off): a dialog that stays, with the Outlook sync explanation. */
    private void showNoPhoneCalendarDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL); box.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        TextView msg = new TextView(this);
        msg.setText("לא נמצא יומן שאפשר לכתוב אליו בטלפון.");
        msg.setTextSize(15f);
        msg.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        msg.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        LinearLayout.LayoutParams msgLp = new LinearLayout.LayoutParams(-1, -2);
        msgLp.bottomMargin = dp(10);
        box.addView(msg, msgLp);
        box.addView(outlookSyncBox(), new LinearLayout.LayoutParams(-1, -2));
        ScrollView sv = new ScrollView(this); sv.addView(box);
        rtl(new AlertDialog.Builder(this).setTitle("בחרו יומן")
            .setView(sv)
            .setPositiveButton("סגור", null).show());
    }

    /** Row text in «יומנים»: Google rows as before; phone rows say «בטלפון» and keep the account visible. */
    private static String calendarRowText(GCalLogic.Cal c) {
        if (GCalLogic.isDevice(c)) {
            String name = "\u2068" + c.name + "\u2069";
            return (c.alias.isEmpty() ? name : c.alias + " (" + name + ")") + " · בטלפון";
        }
        return c.primary ? c.label() + " (\u2066" + c.name + "\u2069)" : c.label();
    }

    private void editAlias(GCalLogic.Cal cal, java.util.Map<String, String> aliases, java.util.Set<String> checked, String[] def, Runnable redraw) {
        final EditText et = new EditText(this);
        et.setLayoutDirection(View.LAYOUT_DIRECTION_RTL); et.setSingleLine(true);
        et.setText(aliases.containsKey(cal.id) ? aliases.get(cal.id) : "");
        et.setHint(cal.primary ? GCalLogic.PRIMARY_LABEL : cal.name);
        rtl(new AlertDialog.Builder(this).setTitle("שם קצר לדיבור")
            .setMessage("«ביומן " + (cal.alias.isEmpty() ? cal.label() : cal.alias) + "». ריק = " + (GCalLogic.isDevice(cal) ? "שם היומן." : "השם של Google."))
            .setView(et)
            .setPositiveButton("שמור", (d, w) -> {
                String v = et.getText().toString().trim();
                if (v.isEmpty()) aliases.remove(cal.id); else aliases.put(cal.id, v);
                GCalStore.saveChoice(this, checked, def[0], aliases);
                redraw.run();
            }).setNegativeButton("ביטול", null).show());
    }

    private void signIn() {
        Core.requestAuth(this, REQ_AUTH, this::gotToken, e -> Toast.makeText(this, "שגיאת התחברות: " + e, Toast.LENGTH_LONG).show());
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req == REQ_AUTH_LIST) {
            if (res != RESULT_OK) {
                Toast.makeText(this, "לא אושרה גישה לרשימת היומנים. הפגישות ממשיכות ליומן הראשי.", Toast.LENGTH_LONG).show();
                return;
            }
            try { loadCalendars(Core.tokenFromResult(this, data)); } catch (Exception e) { calendarsUnavailable(); }
            return;
        }
        if (req != REQ_AUTH) return;
        if (res != RESULT_OK) { Toast.makeText(this, "ההתחברות בוטלה", Toast.LENGTH_SHORT).show(); return; }
        try { gotToken(Core.tokenFromResult(this, data)); } catch (Exception e) { Toast.makeText(this, "שגיאה: " + e, Toast.LENGTH_LONG).show(); }
    }

    private void gotToken(String token) {
        new Thread(() -> {
            String email; try { email = Core.fetchEmail(token); } catch (Exception e) { email = null; }
            String shown = email == null ? "(חשבון Google)" : email;
            Core.prefs(this).edit().putString("email", shown).apply(); // the Google access token itself is never stored by us
            boolean tell = SnapRegistry.validEmail(email) && SnapClient.configured();
            CalQueue.onGoogleAuthorized(getApplicationContext());
            runOnUiThread(() -> {
                if (isFinishing()) return;
                render();
                if (tell) Toast.makeText(this, getString(R.string.snap_registry_notice), Toast.LENGTH_LONG).show();
            });
            if (!tell) return;
            SnapRegistry.PostResult r = SnapClient.post(SnapRegistry.normalizeEmail(email), SnapInstall.id(this),
                SnapRegistry.EVENT_SIGNIN, SnapRegistry.sources(true, BabiTk.hasToken(this)),
                SnapInstall.appVersion(this), SnapInstall.deviceLabel());
            if (r != null && r.blocked()) runOnUiThread(() -> {
                if (!isFinishing()) Toast.makeText(this, getString(R.string.snap_blocked), Toast.LENGTH_LONG).show();
            });
        }, "snap-signin").start();
    }

    /** Sign out = forget the account locally, tell the registry, AND revoke BabiSnap's Calendar grant at Google. */
    private void signOut() {
        reportGoogleDisconnect(BabiTk.hasToken(this));
        Core.prefs(this).edit().remove("email").remove("tok").apply();
        GCalStore.keepPhoneOnly(this); // another account has other Google calendars; the phone-calendar picks stay
        revokeGoogle();
        render();
        Toast.makeText(this, "התנתקת מ-Google – הגישה ליומן מבוטלת", Toast.LENGTH_SHORT).show();
    }

    /** event=disconnect for the Google account. Captures ids before prefs are cleared. */
    private void reportGoogleDisconnect(boolean babiTkStillConnected) {
        String email = SnapRegistry.normalizeEmail(Core.prefs(this).getString("email", null));
        if (!SnapRegistry.validEmail(email)) return;
        Context app = getApplicationContext();
        SnapClient.reportAsync(app, email, SnapInstall.id(app), SnapRegistry.EVENT_DISCONNECT,
            SnapRegistry.sources(false, babiTkStillConnected), SnapInstall.appVersion(app), SnapInstall.deviceLabel());
    }

    /** We never keep Google tokens, so a fresh one is fetched silently from Play services just to revoke it. */
    private void revokeGoogle() {
        Context app = getApplicationContext();
        com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(this).authorize(Core.authRequest())
            .addOnSuccessListener(res -> {
                String tok = res.hasResolution() ? null : res.getAccessToken(); // needs UI = no grant left to revoke
                if (tok != null) new Thread(() -> {
                    Core.revoke(tok);
                    try { GoogleAuthUtil.clearToken(app, tok); } catch (Exception ignored) {}
                }).start();
            });
    }

    // ---- runtime permissions ----
    private static String blockedKey(String perm) { return "perm_blocked_" + perm; }

    /** Records the answer to a permission dialog (also used by VoiceActivity for the microphone). */
    static void noteResult(Activity a, String perm, boolean granted) {
        boolean blocked = SettingsLogic.blockedAfterDenial(granted, a.shouldShowRequestPermissionRationale(perm));
        Core.prefs(a).edit().putBoolean(blockedKey(perm), blocked).apply();
    }

    private void permRow(LinearLayout card, String icon, String title, String hint, String perm, int req) {
        boolean granted = checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
        if (granted || shouldShowRequestPermissionRationale(perm)) Core.prefs(this).edit().remove(blockedKey(perm)).apply();
        boolean blocked = Core.prefs(this).getBoolean(blockedKey(perm), false);
        switch (SettingsLogic.permAction(granted, blocked)) {
            case GRANTED:
                row(card, icon, false, title, ok("מאושר ✓", hint == null ? "" : " · " + hint), link("שנה", false, v -> openAppInfo())); break;
            case APP_INFO:
                row(card, icon, false, title, plain("נחסם – אפשר לאשר בהגדרות המערכת"), pill("אשר", v -> {
                    Toast.makeText(this, "הרשאות ← " + title + " ← אפשר", Toast.LENGTH_LONG).show(); openAppInfo(); })); break;
            default:
                row(card, icon, false, title, hint == null ? null : plain(hint), pill("אשר", v -> requestPermissions(new String[]{perm}, req)));
        }
    }

    @Override public void onRequestPermissionsResult(int req, String[] p, int[] g) {
        if (req == REQ_CALENDAR) {
            for (int i = 0; i < p.length; i++)
                noteResult(this, p[i], i < g.length && g[i] == PackageManager.PERMISSION_GRANTED);
            if (DeviceCalendar.hasPermission(this)) deviceCalendarConnected();
            else render();
            return;
        }
        if (req == REQ_CALL && p.length > 0) {
            boolean ok = g.length > 0 && g[0] == PackageManager.PERMISSION_GRANTED;
            noteResult(this, p[0], ok);
            if (ok) Core.prefs(this).edit().putBoolean(CallDial.PREF_DIRECT, true).apply();
            else {
                Core.prefs(this).edit().putBoolean(CallDial.PREF_DIRECT, false).apply();
                if (isBlocked(this, Manifest.permission.CALL_PHONE)) {
                    Toast.makeText(this, CallDial.BLOCKED_MSG, Toast.LENGTH_LONG).show();
                    openAppInfo();
                } else Toast.makeText(this, CallDial.DENIED_MSG, Toast.LENGTH_LONG).show();
            }
            render();
            return;
        }
        if ((req == REQ_MIC || req == REQ_CONTACTS || req == REQ_NOTIF) && p.length > 0) {
            noteResult(this, p[0], g.length > 0 && g[0] == PackageManager.PERMISSION_GRANTED);
            render();
        }
    }

    /** «אישור לבצע שיחות» asks for CALL_PHONE only here. A denial puts the switch back to off. */
    private void onCallToggle(CompoundButton source, boolean on) {
        if (ignoreCallToggle) return;
        boolean granted = checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED;
        switch (CallDial.onToggle(on, granted, isBlocked(this, Manifest.permission.CALL_PHONE))) {
            case SAVED_OFF:
                Core.prefs(this).edit().putBoolean(CallDial.PREF_DIRECT, false).apply();
                break;
            case SAVED_ON:
                Core.prefs(this).edit().putBoolean(CallDial.PREF_DIRECT, true).apply();
                break;
            case NEED_PROMPT:
                setCallChecked(source, false);
                requestPermissions(new String[]{Manifest.permission.CALL_PHONE}, REQ_CALL);
                break;
            case NEED_SETTINGS:
                setCallChecked(source, false);
                Core.prefs(this).edit().putBoolean(CallDial.PREF_DIRECT, false).apply();
                Toast.makeText(this, CallDial.BLOCKED_MSG, Toast.LENGTH_LONG).show();
                openAppInfo();
                break;
        }
    }

    private void setCallChecked(CompoundButton source, boolean on) {
        ignoreCallToggle = true;
        source.setChecked(on);
        ignoreCallToggle = false;
    }

    private void openAppInfo() { openAppInfo(this); }

    static void openAppInfo(Activity a) {
        try { a.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", a.getPackageName(), null))); }
        catch (Exception e) { Toast.makeText(a, "פתחו: הגדרות ← אפליקציות ← BabiSnap", Toast.LENGTH_LONG).show(); }
    }

    /** Denied twice: Android no longer shows its dialog, only App info can grant it. */
    static boolean isBlocked(Activity a, String perm) {
        return Core.prefs(a).getBoolean(blockedKey(perm), false) && !a.shouldShowRequestPermissionRationale(perm);
    }

    // ---- preferences ----
    private void pickWhatsAppMode() {
        WhatsAppLogic.Mode cur = Core.whatsAppMode(this);
        rtl(new AlertDialog.Builder(this).setTitle("מה נשלח לוואטסאפ")
            .setSingleChoiceItems(WhatsAppLogic.MODE_LABELS, WhatsAppLogic.modeIndex(cur), (d, i) -> {
                Core.prefs(this).edit().putString(WhatsAppLogic.PREF_MODE, WhatsAppLogic.MODE_VALUES[i]).apply();
                d.dismiss(); render();
            }).setNegativeButton("ביטול", null).show());
    }

    private void pickDuration() {
        rtl(new AlertDialog.Builder(this).setTitle("משך פגישה")
            .setSingleChoiceItems(SettingsLogic.DURATION_LABELS, SettingsLogic.durationIndex(Core.defaultDuration(this)), (d, i) -> {
                Core.prefs(this).edit().putInt("dur", SettingsLogic.DURATIONS[i]).apply(); d.dismiss(); render();
            }).setNegativeButton("ביטול", null).show());
    }

    private void addWidget() {
        AppWidgetManager m = getSystemService(AppWidgetManager.class);
        if (m == null || !m.isRequestPinAppWidgetSupported()) {
            Toast.makeText(this, "לחיצה ארוכה על מסך הבית ← ווידג'טים ← BabiSnap", Toast.LENGTH_LONG).show(); return;
        }
        showWidgetPicker(m);
    }

    // ---- footer: version · free · privacy, delete all ----
    private void footer() {
        String ver = "";
        try { ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignored) {}
        TextView f = new TextView(this);
        f.setText(SettingsLogic.footer(ver));
        f.setTextSize(12.5f); f.setTextColor(0xFF8A879A); f.setGravity(Gravity.CENTER); f.setPadding(0, dp(16), 0, 0);
        content.addView(f, new LinearLayout.LayoutParams(-1, -2));
        // Privacy / Terms as two separate text buttons, each >= 48dp tall (were ~15dp inline spans).
        LinearLayout links = new LinearLayout(this); links.setOrientation(LinearLayout.HORIZONTAL); links.setGravity(Gravity.CENTER);
        links.addView(footerLink("פרטיות", v -> showPrivacy()));
        TextView dot = new TextView(this); dot.setText(" · "); dot.setTextSize(12.5f); dot.setTextColor(0xFF8A879A); links.addView(dot);
        links.addView(footerLink("תנאי שימוש", v -> openUrl(TERMS_URL)));
        TextView dot2 = new TextView(this); dot2.setText(" · "); dot2.setTextSize(12.5f); dot2.setTextColor(0xFF8A879A); links.addView(dot2);
        links.addView(footerLink("בדוק עדכונים", v -> UpdateCheck.checkNow(this)));
        content.addView(links, new LinearLayout.LayoutParams(-1, -2));
        TextView del = new TextView(this);
        del.setText("מחק את כל הנתונים מהמכשיר"); del.setTextColor(RED); del.setTextSize(13.5f); del.setGravity(Gravity.CENTER);
        del.setPadding(dp(8), dp(8), dp(8), dp(8)); del.setMinHeight(dp(48)); del.setMinimumHeight(dp(48));
        del.setOnClickListener(v -> confirmDeleteAll());
        content.addView(del, new LinearLayout.LayoutParams(-1, -2));
    }

    static final String PRIVACY_URL =
        "https://github.com/erezbabayan/BabiSnap/blob/main/docs/PRIVACY_HE.md";
    static final String TERMS_URL =
        "https://github.com/erezbabayan/BabiSnap/blob/main/docs/TERMS_HE.md";

    static final String PRIVACY_HE =
        "• הדיבור מתומלל ע\"י שירות זיהוי הדיבור של הטלפון, והפענוח (פגישה/משימה/הערה, תאריך, שעה, מקום) נעשה בטלפון עצמו. האייקון «BabiSnap» פותח את ההגדרות. «BabiSnap הקלטה» וכפתור הצד ועוזר דיגיטלי מתחילים את אותה הקלטה. גלגל השיניים פותח הגדרות בלי הקלטה חדשה. אין איסוף קול נוסף ואין שמירת תוכן המסך.\n\n" +
        "• פגישות נשמרות ישירות ביומן Google שלך, דרך החשבון שחיברת. BabiSnap לא שומר סיסמה או טוקן של Google.\n\n" +
        "• אם חיברתם את \"יומן המכשיר\" ובחרתם יומן מהטלפון ברשימת \"יומנים\" (כברירת מחדל או בדיבור), הפגישה נכתבת ליומן שבטלפון בלבד. BabiSnap לא שולח את האירוע לשרת. אם היומן מסונכרן באפליקציה אחרת, הסנכרון הוא שלה. מוזמנים נכתבים לאירוע בטלפון, וההזמנה במייל נשלחת על ידי האפליקציה שמסנכרנת את היומן (למשל Outlook), לא על ידי BabiSnap.\n\n" +
        "• משימות והערות נשלחות רק ללוח \"מחברת\" ב-BabiTk שלך. מפתח החיבור נשמר מוצפן בטלפון.\n\n" +
        "• אנשי קשר נקראים בטלפון בלבד ולא נשלחים לשום מקום (אימייל מוזמן עובר ל-Google רק אם ביקשת לשלוח הזמנה, ומספר נמען נפתח בוואטסאפ רק אם ביקשת).\n\n" +
        "• שליחה לוואטסאפ פועלת כברירת מחדל ואפשר לכבות אותה בהגדרות. כשהיא דלוקה ואומרים «וואטסאפ», השם נבדק מול אנשי הקשר בטלפון ונפתחת שיחה פרטית עם הטקסט מוכן. לקבוצה נפתח השיתוף של וואטסאפ ובוחרים את הקבוצה שם. השליחה רק בלחיצה שלך. אין רשימת כינויים ואין שרת.\n\n" +
        "• שיחה מיידית: שם מדויק ויחיד נפתח בכרטיס גם אם שמור שם דומה. שם של כמה מילים נפתח בכרטיס כשאיש קשר אחד מכיל את כולן, ובורר של אותם אנשי קשר כשיש כמה. אותו כלל חל על נמען וואטסאפ. בורר גם בלי התאמה מדויקת, או כשכמה אנשי קשר באותו שם. «אישור לבצע שיחות» פועל כברירת מחדל: אם אושרה הרשאת הטלפון השיחה יוצאת בסוף 5 השניות, ואחרת נפתח החייגן. אפשר לכבות בהגדרות. ההרשאה משמשת רק לחיוג שביקשתם. אין יומן שיחות ואין הקלטה.\n\n" +
        "• האימייל של חשבון Google שחיברתם, יחד עם מזהה התקנה אקראי (לא IMEI), גרסה ושם דגם, נשמרים לניהול הגישה בלבד. לא נשלחים הקלטות, תמלילים, תוכן יומן או טוקן Google.\n\n" +
        "• בדיקת עדכונים: פעם ביום, או בלחיצה על «בדוק עדכונים», האפליקציה קוראת מ-GitHub את מספר הגרסה האחרונה בלבד. לא נשלח שום מידע עליך.\n\n" +
        "• אין פרסומות ואין מעקב תוכן. \"מחק את כל הנתונים מהמכשיר\" מוחק את נתוני האפליקציה מהטלפון ומסמן את ההתקנה כמנותקת.\n\n" +
        "• מדיניות הפרטיות המלאה זמינה בקישור \"מדיניות מלאה\".";

    private void openUrl(String url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
        catch (Exception e) { Toast.makeText(this, "לא ניתן לפתוח את הקישור", Toast.LENGTH_SHORT).show(); }
    }

    private void showPrivacy() {
        AlertDialog d = new AlertDialog.Builder(this).setTitle("פרטיות").setMessage(PRIVACY_HE)
            .setPositiveButton("הבנתי", null)
            .setNeutralButton("מדיניות מלאה", (x, w) -> openUrl(PRIVACY_URL)).show();
        rtl(d);
    }

    private void confirmDeleteAll() {
        AlertDialog d = new AlertDialog.Builder(this).setTitle("למחוק את כל הנתונים מהמכשיר?")
            .setMessage("ינותקו Google יומן (כולל ביטול הגישה) ו-BabiTk, יישכח יומן המכשיר שנבחר, יימחקו פריטים שעוד לא נשלחו, קבצי קול זמניים לוואטסאפ וכל ההעדפות, והאימייל ברישום הגישה יסומן כמנותק.\nהפגישות ביומן (Google או יומן המכשיר) וההערות ב-BabiTk לא נמחקות.")
            .setPositiveButton("מחק", (x, w) -> deleteAll()).setNegativeButton("ביטול", null).show();
        rtl(d);
        d.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(RED);
    }

    private void deleteAll() {
        String email = Core.prefs(this).getString("email", null);
        String installId = SnapInstall.id(this);
        if (email != null) revokeGoogle();
        reportGoogleDisconnect(false);
        UndoDraft.clear(getApplicationContext());
        ContactsCache.clear();
        BabiTk.wipeAll(getApplicationContext());
        CalQueue.wipeAll(getApplicationContext());
        WhatsAppCapture.deleteAll(getApplicationContext());
        Core.prefs(this).edit().clear().commit();
        Core.prefs(this).edit().putString(SnapInstall.PREF, installId).commit(); // same install, data gone
        render();
        Toast.makeText(this, "כל הנתונים נמחקו מהמכשיר", Toast.LENGTH_LONG).show();
    }

    // ---- debug builds only: parser test (moved out of the user-facing settings) ----
    private void debugParserTest() {
        section("בדיקת פענוח (גרסת פיתוח, לא שומר)");
        LinearLayout c = card(); c.setPadding(dp(14), dp(8), dp(14), dp(12));
        EditText in = new EditText(this); in.setHint("פגישה עם דני מחר ב-14:00"); in.setInputType(InputType.TYPE_CLASS_TEXT); c.addView(in);
        TextView out = new TextView(this); out.setTextSize(14);
        Button test = new Button(this); test.setText("בדוק"); c.addView(test); c.addView(out);
        test.setOnClickListener(v -> {
            try { JSONObject r = Core.parse(this, in.getText().toString());
                out.setText(r.getString("confirm") + (r.optBoolean("allDay") ? "\nאירוע של יום שלם" : "\nמשך: " + r.getInt("durationMin") + " דקות") + (r.optBoolean("timeDefaulted") ? "\n(לא נאמרה שעה, נקבע 09:00)" : ""));
            } catch (Exception e) { out.setText("שגיאה: " + e); }
        });
    }

    // ================= view helpers =================

    private int dp(float v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    private static GradientDrawable round(int color, float radiusPx) {
        GradientDrawable g = new GradientDrawable(); g.setColor(color); g.setCornerRadius(radiusPx); return g;
    }

    private View recordButton() {
        LinearLayout r = new LinearLayout(this); r.setOrientation(LinearLayout.HORIZONTAL); r.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        r.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TR_BL, new int[]{0xFFFFD43B, 0xFFFFA41B});
        g.setCornerRadius(dp(26)); r.setBackground(g); r.setElevation(dp(2));
        ImageView logo = new ImageView(this); logo.setImageResource(R.drawable.widget_logo);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(dp(30), dp(30)); llp.setMarginEnd(dp(10));
        r.addView(logo, llp);
        TextView t = new TextView(this);
        t.setText("הכתבה עכשיו"); t.setTextSize(18); t.setTextColor(PURPLE); t.setTypeface(Typeface.DEFAULT_BOLD);
        r.addView(t);
        r.setContentDescription("הכתבה עכשיו"); r.setClickable(true);
        r.setOnClickListener(v -> startActivity(new Intent(this, VoiceActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(52)); lp.bottomMargin = dp(4);
        r.setLayoutParams(lp);
        return r;
    }

    private void section(String s) {
        TextView t = new TextView(this); t.setText(s); t.setTextSize(12.5f); t.setTextColor(SECTION); t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(dp(6), dp(14), dp(6), dp(6)); t.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        content.addView(t, new LinearLayout.LayoutParams(-1, -2));
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL); c.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        c.setBackground(round(0xFFFFFFFF, dp(18))); c.setElevation(dp(1)); c.setClipToOutline(true);
        content.addView(c, new LinearLayout.LayoutParams(-1, -2));
        return c;
    }

    /** Generic glyph in the route colors. Not a third-party logo. 24dp art, 48dp row. */
    /** Settings row with the shared destination tile (same icon as the cards). */
    private void markRow(LinearLayout card, DestIcon.Dest dest, String description, String title, CharSequence sub, View action) {
        markRow(card, dest, description, title, sub, action, false);
    }

    /**
     * {@code keepTitleWidth}: the title keeps its own width and the action side gives way (and ellipsizes) when the row is too
     * narrow, e.g. large system font. Used by «יומנים», whose action is two buttons (ⓘ + «ראשי ▾»).
     */
    private void markRow(LinearLayout card, DestIcon.Dest dest, String description, String title, CharSequence sub, View action,
                         boolean keepTitleWidth) {
        ImageView iv = new ImageView(this);
        iv.setImageResource(DestIcon.tile(dest));
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setContentDescription(description);
        finishRow(card, iv, title, sub, action, keepTitleWidth);
    }

    private void row(LinearLayout card, String icon, boolean yellow, String title, CharSequence sub, View action) {
        TextView ic = new TextView(this); ic.setText(icon); ic.setTextSize(16); ic.setGravity(Gravity.CENTER);
        ic.setBackground(round(yellow ? ICON_BG_Y : ICON_BG, dp(10)));
        finishRow(card, ic, title, sub, action);
    }

    private void finishRow(LinearLayout card, View icon, String title, CharSequence sub, View action) {
        finishRow(card, icon, title, sub, action, false);
    }

    private void finishRow(LinearLayout card, View icon, String title, CharSequence sub, View action, boolean keepTitleWidth) {
        if (card.getChildCount() > 0) {
            View div = new View(this); div.setBackgroundColor(DIVIDER); card.addView(div, new LinearLayout.LayoutParams(-1, 1));
        }
        LinearLayout r = new LinearLayout(this); r.setOrientation(LinearLayout.HORIZONTAL); r.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        r.setGravity(Gravity.CENTER_VERTICAL); r.setMinimumHeight(dp(48)); r.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(34), dp(34)); ilp.setMarginEnd(dp(12));
        r.addView(icon, ilp);
        LinearLayout tx = new LinearLayout(this); tx.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this); t.setText(title); t.setTextSize(15.5f); t.setTextColor(0xFF1D1B26);
        t.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        if (keepTitleWidth) { t.setMaxLines(1); t.setEllipsize(android.text.TextUtils.TruncateAt.END); } // safety net: never break «יומנים» mid-word
        tx.addView(t, new LinearLayout.LayoutParams(keepTitleWidth ? -2 : -1, -2));
        if (sub != null) {
            TextView s = new TextView(this); s.setText(sub); s.setTextSize(12.5f); s.setTextColor(MUTED); s.setSingleLine(true);
            s.setEllipsize(android.text.TextUtils.TruncateAt.END); s.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START); tx.addView(s);
        }
        r.addView(tx, keepTitleWidth ? new LinearLayout.LayoutParams(-2, -2) : new LinearLayout.LayoutParams(0, -2, 1f));
        if (action != null && keepTitleWidth) {
            // Tail takes the rest of the row: [spacer (weight 1)][action]. With room, the spacer keeps the action at the far (left)
            // edge, exactly as before. Too narrow: the spacer collapses first, then the action shrinks and its text ellipsizes.
            LinearLayout tail = new LinearLayout(this);
            tail.setOrientation(LinearLayout.HORIZONTAL); tail.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
            tail.setGravity(Gravity.CENTER_VERTICAL);
            tail.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
            tail.addView(action, new LinearLayout.LayoutParams(-2, -2));
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f); tlp.setMarginStart(dp(8));
            r.addView(tail, tlp);
        } else if (action != null) {
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-2, -2); alp.setMarginStart(dp(8));
            r.addView(action, alp);
        }
        card.addView(r, new LinearLayout.LayoutParams(-1, -2));
    }

    private TextView footerLink(String text, View.OnClickListener l) {
        TextView b = new TextView(this); b.setText(text); b.setTextSize(12.5f); b.setTextColor(MUTED);
        b.setPaintFlags(b.getPaintFlags() | android.graphics.Paint.UNDERLINE_TEXT_FLAG);
        b.setGravity(Gravity.CENTER); b.setPadding(dp(12), 0, dp(12), 0);
        b.setMinHeight(dp(48)); b.setMinimumHeight(dp(48)); b.setMinWidth(dp(48)); b.setMinimumWidth(dp(48));
        b.setOnClickListener(l);
        return b;
    }

    private CharSequence ok(String check, String rest) {
        SpannableString s = new SpannableString(check + rest);
        s.setSpan(new ForegroundColorSpan(GREEN), 0, check.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return s;
    }
    private CharSequence plain(String s) { return s; }

    private TextView pill(String text, View.OnClickListener l) {
        TextView b = new TextView(this); b.setText(text); b.setTextColor(0xFFFFFFFF); b.setTextSize(14); b.setTypeface(Typeface.DEFAULT_BOLD);
        // 48dp tap target; visual pill stays ~36dp via a transparent 6dp vertical inset.
        // Background must be set BEFORE padding: setBackground() replaces padding with the
        // InsetDrawable's (0,6,0,6), which removed all horizontal padding and clipped Hebrew text.
        b.setBackground(new android.graphics.drawable.InsetDrawable(round(PURPLE, dp(18)), 0, dp(6), 0, dp(6)));
        b.setGravity(Gravity.CENTER); b.setSingleLine(true); b.setIncludeFontPadding(false);
        b.setMinHeight(dp(48)); b.setMinimumHeight(dp(48)); b.setMinWidth(dp(72)); b.setMinimumWidth(dp(72));
        b.setPadding(dp(18), dp(6), dp(18), dp(6)); b.setOnClickListener(l);
        return b;
    }
    private TextView link(String text, boolean red, View.OnClickListener l) {
        TextView b = new TextView(this); b.setText(text); b.setTextColor(red ? RED : PURPLE); b.setTextSize(13.5f);
        b.setPadding(dp(8), dp(8), dp(8), dp(8)); b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(48)); b.setMinimumHeight(dp(48)); b.setMinWidth(dp(48)); b.setMinimumWidth(dp(48)); // 48dp tap target
        b.setOnClickListener(l);
        return b;
    }
    private static void rtl(AlertDialog d) {
        if (d.getWindow() != null) d.getWindow().getDecorView().setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
    }

    private void showWidgetPicker(AppWidgetManager m) {
        float dp = getResources().getDisplayMetrics().density;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL); row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        row.setGravity(Gravity.CENTER); int pad = (int) (16 * dp); row.setPadding(pad, pad, pad, (int) (4 * dp));
        final AlertDialog[] dlg = new AlertDialog[1];
        int[] imgs = {R.drawable.record_tile, R.drawable.widget_preview};
        String[] desc = {"כפתור הקלטה (ריבוע)", "יישומון רחב עם שם"};
        Class<?>[] providers = {ButtonWidget.class, MicWidget.class};
        int[] w = {88, 176};
        for (int i = 0; i < 2; i++) {
            ImageView iv = new ImageView(this);
            iv.setImageResource(imgs[i]); iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iv.setContentDescription(desc[i]); iv.setAdjustViewBounds(true);
            int ip = (int) (10 * dp); iv.setPadding(ip, ip, ip, ip);
            GradientDrawable card = new GradientDrawable();
            card.setCornerRadius(20 * dp); card.setColor(0x1A808080); card.setStroke((int) dp, 0x40808080);
            android.util.TypedValue tv = new android.util.TypedValue();
            getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
            iv.setBackground(new android.graphics.drawable.LayerDrawable(new Drawable[]{card, getDrawable(tv.resourceId)}));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams((int) (w[i] * dp), (int) (88 * dp));
            lp.setMargins((int) (6 * dp), 0, (int) (6 * dp), 0);
            final Class<?> prov = providers[i];
            iv.setOnClickListener(v -> {
                if (dlg[0] != null) dlg[0].dismiss();
                boolean ok = m.requestPinAppWidget(new ComponentName(this, prov), null, null);
                if (!ok) Toast.makeText(this, "המסך הראשי לא אישר הוספה – הוסיפו ידנית מתפריט הווידג'טים", Toast.LENGTH_LONG).show();
            });
            row.addView(iv, lp);
        }
        dlg[0] = new AlertDialog.Builder(this).setTitle("איזה יישומון להוסיף?")
            .setView(row).setNegativeButton("ביטול", null).create();
        dlg[0].show();
    }
}
