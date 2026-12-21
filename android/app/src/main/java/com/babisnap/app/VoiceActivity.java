package com.babisnap.app;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.view.Gravity;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import android.widget.Toast;
import android.Manifest;
import android.content.pm.PackageManager;
import android.speech.RecognitionListener;
import android.speech.SpeechRecognizer;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Widget/launcher target: speech (he-IL) -> parse on device -> (optional confirm) -> durable calendar / BabiTk queue.
 *  WhatsApp is a separate destination (setting on by default, can be turned off) and never writes those queues.
 *  An immediate call ("תתקשר לתמרי", no future date or time) opens the system dialer (or dials directly when «אישור לבצע שיחות» is on and CALL_PHONE granted) and never writes those queues. */
public class VoiceActivity extends Activity {
    static final int REQ_SPEECH = 1, REQ_AUTH = 2, REQ_MIC = 3, REQ_CONTACTS = 4, REQ_WA = WhatsAppShare.REQ;
    private JSONObject parsed; private String spoken; private java.util.List<String> spokenTags = new java.util.ArrayList<>();
    /** Speech hypotheses, primary first. Contact matching unions them; routing uses the first. */
    private final List<String> heard = new ArrayList<>();

    private SpeechRecognizer rec; private View logo, halo; private TextView status, partial, retry;
    private int listenRetries;
    private WhatsAppCapture waAudio;
    private boolean waRecording;
    private long waRecStart, waQuietMs;
    private boolean waPending, waHandedOff, waLeft, waCaptureGaveUp, waConfirming, waGroup, waAskingContacts;
    private Runnable waCommit;
    private String waText = "";
    private String waBody = "";
    private String waGroupName = "";
    private WhatsAppRecipients.Contact waPerson;
    private WhatsAppRecipients.Command waCommand;
    private final List<WhatsAppRecipients.Contact> waContacts = new ArrayList<>();
    private Runnable waAfterContacts;
    /** Drops a contact load or a recipient lookup that finishes after a cancel, a restart or a newer lookup. */
    private final ResolveGate waGate = new ResolveGate();
    private Uri waUri;
    private android.animation.ObjectAnimator waAnim;
    private boolean callPending, callConfirming, callAskingContacts, callDialed;
    private String callName = "";
    private WhatsAppRecipients.Contact callPerson;
    private final List<WhatsAppRecipients.Contact> callContacts = new ArrayList<>();
    private Runnable callAfterContacts;
    private CallCountdownView callRing;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        UndoDraft.recover(getApplicationContext()); // enqueue any 5s undo draft orphaned by process death
        SnapHeartbeat.onAppOpen(getApplicationContext()); // returns at once: its work runs on a background thread
        // Recreate after process death: never leave a blank dialog — start a fresh listen session.
        if (b != null) {
            beginListenUi();
            return;
        }
        beginListenUi();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        // Back-to-back from MainActivity/widget while Undo (or listen) is open: commit then re-listen.
        // A WhatsApp card and a call card are not queue items — leaving them cancels, it does not save.
        if (chooserOpen) chooseRoute(RouteChooser.DEFAULT); // unanswered chooser keeps the old default: a note
        if (callPending && !callDialed) cancelCall(null);
        else if (waPending && !waHandedOff) cancelWhatsApp(null);
        else if ((pendingBody != null || pendingMeeting) && !committed) commitPending();
        else if (pickerMode && !cardClosed && !awaitingConsent) finishInvites();
        restartListening();
    }

    private void beginListenUi() {
        Core.prewarmParser(getApplicationContext()); // background: Rhino + parser.js ready before speech ends
        ContactsCache.prewarm(getApplicationContext()); // background, RAM-only, only when READ_CONTACTS is already granted
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { systemDialog(); return; }
        try { requestWindowFeature(Window.FEATURE_NO_TITLE); } catch (Exception ignored) {}
        WhatsAppCapture.sweep(getCacheDir());
        setContentView(R.layout.activity_listen);
        getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        keepScreenOn(true);
        setFinishOnTouchOutside(false);
        logo = findViewById(R.id.logo); halo = findViewById(R.id.halo);
        status = findViewById(R.id.status); partial = findViewById(R.id.partial);
        retry = findViewById(R.id.retry);
        retry.setOnClickListener(v -> { if (isFinishing() || cardClosed) return; listen(true); });
        findViewById(R.id.cancel).setOnClickListener(v -> { ended = true; tick.removeCallbacks(ticker); stopRec(); dropDraft(); done(null); });
        findViewById(R.id.settings).setOnClickListener(v -> openSettings());
        logo.setOnClickListener(v -> tapToFinish()); halo.setOnClickListener(v -> tapToFinish());
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) listen(false);
        else requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
    }

    /** Settings gear. The extra keeps a launcher-style return from starting another recording. */
    private void openSettings() {
        ended = true;
        tick.removeCallbacks(ticker);
        stopRec();
        startActivity(RecordLaunch.settings(this));
        finish();
    }

    /** Reset session state and open the mic again (after onNewIntent commit). */
    private void restartListening() {
        chooserOpen = false; chooserFor = null; ui.removeCallbacks(chooserExpire);
        ui.removeCallbacks(commit); ui.removeCallbacks(closeCard); ui.removeCallbacks(pickerTimeout); ui.removeCallbacks(waExpire); ui.removeCallbacks(callExpire);
        ended = true; tick.removeCallbacks(ticker); stopRec();
        waGate.cancel();
        if (waHandedOff) { waAudio = null; waUri = null; } else discardWa();
        waPending = false; waHandedOff = false; waLeft = false; waConfirming = false; waGroup = false; waAskingContacts = false;
        waCommit = null;
        waText = ""; waBody = ""; waGroupName = ""; waPerson = null; waCommand = null; waAfterContacts = null; waContacts.clear();
        callPending = false; callConfirming = false; callAskingContacts = false; callDialed = false;
        callName = ""; callPerson = null; callAfterContacts = null; callContacts.clear();
        stopCallFx();
        pendingBody = null; pendingId = null; pendingMeeting = false; committed = false;
        cardClosed = false; awaitingConsent = false; pickerMode = false;
        invitees.clear(); inviteQueries = new ArrayList<>();
        draftId = null; parsed = null; spoken = null; spokenTags = new ArrayList<>();
        jobClientId = null;
        listenRetries = 0; waCaptureGaveUp = false;
        stopVoiceTake();
        heard.clear();
        beginListenUi();
    }

    @Override public void onRequestPermissionsResult(int req, String[] p, int[] g) {
        if (req == REQ_CONTACTS) {
            boolean ok = g.length > 0 && g[0] == PackageManager.PERMISSION_GRANTED;
            MainActivity.noteResult(this, Manifest.permission.READ_CONTACTS, ok);
            if (callPending) {
                callAskingContacts = false;
                if (ok) loadCallContacts();
                else { callContacts.clear(); if (callAfterContacts != null) callAfterContacts.run(); }
                return;
            }
            if (waPending) {
                waAskingContacts = false;
                if (ok) loadWaContacts();
                else { waContacts.clear(); if (waAfterContacts != null) waAfterContacts.run(); }
                return;
            }
            if (ok) resolveInvites(); else noPermission();
            return;
        }
        if (req != REQ_MIC) return;
        MainActivity.noteResult(this, Manifest.permission.RECORD_AUDIO, g.length > 0 && g[0] == PackageManager.PERMISSION_GRANTED);
        if (g.length > 0 && g[0] == PackageManager.PERMISSION_GRANTED) listen(false); else systemDialog();
    }

    private Intent speechIntent() {
        return new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "he-IL")
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "he-IL")
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            // Fixed for the whole session, so a call phrase cannot switch these mid-listen.
            // SilenceDetector ends a call command after 1.5s of unchanged partials instead.
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 4000L)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 4000L)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, Core.whatsAppEnabled(this)
                ? "פגישה, משימה, שיחה, הערה או וואטסאפ?" : "פגישה, משימה, שיחה או הערה?");
    }

    private void systemDialog() {
        try { startActivityForResult(speechIntent(), REQ_SPEECH); }
        catch (ActivityNotFoundException e) { done("אין שירות זיהוי דיבור בטלפון (התקינו את אפליקציית Google)"); }
    }

    private void showNetworkError() {
        if (status != null) status.setText("אין חיבור לאינטרנט");
        if (partial != null) partial.setText("בדוק רשת ונסה שוב");
        if (retry != null) retry.setVisibility(View.VISIBLE);
        if (halo != null) {
            halo.animate().cancel();
            halo.setScaleX(1f); halo.setScaleY(1f);
            halo.setAlpha(0.55f);
        }
        if (logo != null) {
            logo.animate().cancel();
            logo.setScaleX(1f); logo.setScaleY(1f);
        }
    }

    /** Clears the no-network card and restores «מקשיב…» when listen() starts again. */
    private void hideNetworkError() {
        if (retry != null && retry.getVisibility() != View.GONE) {
            retry.setVisibility(View.GONE);
            if (status != null) status.setText("מקשיב…");
            if (partial != null) partial.setText("");
        }
        if (halo != null) halo.setAlpha(1f);
    }

    private void pulse(float level) {
        float s = 1f + Math.max(0f, Math.min(1f, (level + 2f) / 12f)) * 0.35f;
        halo.animate().scaleX(s).scaleY(s).setDuration(90).start();
        logo.animate().scaleX(1f + (s - 1f) * 0.25f).scaleY(1f + (s - 1f) * 0.25f).setDuration(90).start();
    }

    private SilenceDetector silence; private boolean ended;
    private final android.os.Handler tick = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable ticker = new Runnable() { public void run() {
        if (ended || silence == null) return;
        SilenceDetector.Action a = silence.check(android.os.SystemClock.elapsedRealtime());
        if (a == SilenceDetector.Action.WAIT) { tick.postDelayed(this, 250); return; }
        String t = silence.lastText();
        if (t.isEmpty()) { endRecording(null); done("לא נשמע דיבור"); } else endRecording(t);
    } };

    private void tapToFinish() {
        if (ended) return;
        String t = silence == null ? "" : silence.lastText();
        if (!t.isEmpty()) endRecording(t);
        else if (rec != null) { rec.stopListening(); status.setText("מעבד…"); }
    }

    private void endRecording(String text) {
        if (ended) return;
        ended = true; tick.removeCallbacks(ticker);
        if (rec != null) { try { rec.stopListening(); } catch (Exception ignored) {} }
        stopRec();
        stopWaCapture();
        if (text != null && !text.isEmpty()) {
            if (heard.isEmpty()) heard.add(text);
            partial.setText(text);
            handleSpoken(text);
        }
    }

    private void listen(boolean isRetry) {
        if (!isRetry) { listenRetries = 0; waCaptureGaveUp = false; }
        hideNetworkError();
        silence = new SilenceDetector(android.os.SystemClock.elapsedRealtime()); ended = false;
        tick.removeCallbacks(ticker); tick.postDelayed(ticker, 250);
        stopRec();
        rec = SpeechRecognizer.createSpeechRecognizer(this);
        rec.setRecognitionListener(new RecognitionListener() {
            public void onReadyForSpeech(Bundle p) { status.setText("מקשיב… (הקש לסיום)"); startWaCaptureIfWanted(); }
            public void onBeginningOfSpeech() {}
            public void onRmsChanged(float db) { pulse(db); }
            public void onBufferReceived(byte[] buf) {}
            public void onEndOfSpeech() { status.setText("מעבד…"); pulse(-2f); }
            public void onError(int err) {
                if (ended) return;
                String t = silence.lastText();
                if (!t.isEmpty()) { endRecording(t); return; }
                // A second recorder can take the mic from the recognizer. Drop it and listen once more.
                if (waAudio != null && waAudio.isRecording() && !waCaptureGaveUp) {
                    waCaptureGaveUp = true;
                    discardWa();
                    ended = true; tick.removeCallbacks(ticker); stopRec();
                    tick.postDelayed(() -> {
                        if (isFinishing() || cardClosed) return;
                        status.setText("מנסה שוב…");
                        listen(true);
                    }, 350L);
                    return;
                }
                if ((err == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || err == SpeechRecognizer.ERROR_CLIENT)
                        && listenRetries < 2) {
                    listenRetries++;
                    ended = true; tick.removeCallbacks(ticker); stopRec();
                    final int attempt = listenRetries;
                    tick.postDelayed(() -> {
                        if (isFinishing() || cardClosed) return;
                        status.setText("מנסה שוב…");
                        listen(true);
                    }, 350L * attempt);
                    return;
                }
                ended = true; tick.removeCallbacks(ticker);
                stopRec();
                if (err == SpeechRecognizer.ERROR_NO_MATCH || err == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) done("לא נשמע דיבור");
                else if (NetworkListenError.stayInApp(err)) showNetworkError();
                else systemDialog();
            }
            public void onPartialResults(Bundle r) {
                ArrayList<String> a = r.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (ended || a == null || a.isEmpty()) return;
                partial.setText(a.get(0)); silence.partial(a.get(0), android.os.SystemClock.elapsedRealtime());
                remember(SilenceDetector.hypotheses(a, silence.lastText()));
            }
            public void onResults(Bundle r) {
                ArrayList<String> a = r.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (ended) return;
                remember(SilenceDetector.hypotheses(a, silence.lastText()));
                String t = SilenceDetector.pick(a, silence.lastText());
                if (t.isEmpty()) { endRecording(null); done(null); } else endRecording(t);
            }
            public void onEvent(int t, Bundle p) {}
        });
        rec.startListening(speechIntent());
    }

    private void stopRec() { if (rec != null) { try { rec.destroy(); } catch (Exception ignored) {} rec = null; } }

    private void remember(List<String> list) {
        heard.clear();
        if (list != null) heard.addAll(list);
    }
    @Override protected void onDestroy() {
        ended = true; tick.removeCallbacks(ticker); ui.removeCallbacks(waExpire); ui.removeCallbacks(callExpire); stopRec();
        waGate.cancel();
        if (!waHandedOff) discardWa();
        keepScreenOn(false);
        super.onDestroy();
    }

    private void handleSpoken(String text) {
        Tags.Result tr = Tags.extract(text, Tags.names(this));
        spoken = tr.text; spokenTags = tr.tags;
        try { parsed = Core.parse(this, spoken); } catch (Exception e) { done("שגיאת פענוח: " + e.getMessage()); return; }
        boolean explicitTime = !parsed.optBoolean("timeDefaulted", true) || parsed.optBoolean("allDay", false);
        Classifier.Result c = Classifier.classify(spoken, explicitTime, Core.whatsAppEnabled(this));
        RouteGate.Dest dest = RouteGate.dest(c.kind);
        if (dest == RouteGate.Dest.WHATSAPP
                && WhatsAppGroupShare.entersWhatsApp(WhatsAppRecipients.parse(spoken == null ? "" : spoken).target)) {
            showWhatsApp(c); return;
        }
        if (dest == RouteGate.Dest.WHATSAPP) {
            c = Classifier.classify(spoken, explicitTime, false);
            dest = RouteGate.dest(c.kind);
        }
        if (RouteChooser.shouldAsk(c, parsed.optBoolean("dateDefaulted", true),
                parsed.optBoolean("timeDefaulted", true), !spokenTags.isEmpty())) {
            showChooser(c); return;
        }
        routeClassified(c);
    }

    /** Everything after classification: unchanged routing, also used once the chooser has an answer. */
    private void routeClassified(Classifier.Result c) {
        RouteGate.Dest dest = RouteGate.dest(c.kind);
        if (dest == RouteGate.Dest.CALL) { showCall(c); return; }
        discardWa();
        if (dest != RouteGate.Dest.CALENDAR) { showSaved(c); return; }
        c = routeGoogleCalendars(c);
        // Re-parse the text after destination/command words were stripped, so "יומן" / "לקלנדר" never stay in the title.
        try {
            if (c.stripped.isEmpty()) {
                parsed.put("title", "אירוע");
                parsed.put("titleFull", "אירוע");
            } else if (!c.stripped.equals(Classifier.normalize(spoken))) {
                parsed = Core.parse(this, c.stripped);
            }
        } catch (Exception ignored) {}
        armMeetingDraft();
        showMeeting();
    }

    // ---- several Google calendars («יומנים»). All empty/inactive unless the user chose beyond primary in Settings. ----
    private final List<GCalLogic.Cal> calEnabled = new ArrayList<>();
    private final List<GCalLogic.Cal> calTargets = new ArrayList<>();
    private final List<List<GCalLogic.Cal>> calAmbiguous = new ArrayList<>();
    private GCalLogic.Cal calDefault;
    private String calFallback; // label of a phone calendar that is not usable now (meeting goes to Google primary)
    private TextView calChip;
    private android.animation.ObjectAnimator meetingBarAnim;

    /**
     * Reads «ביומן עבודה» from the sentence and removes the calendar name from the text the classifier/parser see
     * (the word «ביומן» stays, so classification is the same as for «ביומן» alone; day/time parsing is untouched).
     * Does nothing (returns c) when the feature is not active or no enabled calendar is named.
     */
    private Classifier.Result routeGoogleCalendars(Classifier.Result c) {
        calEnabled.clear(); calTargets.clear(); calAmbiguous.clear(); calDefault = null; calFallback = null;
        try {
            GCalStore.migrateLegacyDevice(this); // the old «יעד לפגישות» no longer skips «יומנים»: it became the default there (once)
            if (!GCalStore.active(this)) return c;
            calEnabled.addAll(GCalStore.enabled(this));
            calDefault = GCalStore.defaultCal(this);
            GCalLogic.Routing rt = GCalLogic.route(spoken, calEnabled);
            if (rt.matched) { calTargets.addAll(GCalLogic.singleDestination(rt.targets)); calAmbiguous.addAll(rt.ambiguous); }
            checkPhoneCalendars();
            if (!rt.matched) return c;
            boolean explicitTime = !parsed.optBoolean("timeDefaulted", true) || parsed.optBoolean("allDay", false);
            Classifier.Result c2 = Classifier.classify(rt.text, explicitTime, Core.whatsAppEnabled(this));
            return RouteGate.dest(c2.kind) == RouteGate.Dest.CALENDAR ? c2 : c;
        } catch (Exception e) {
            // never break recording → Calendar: any problem here = old behaviour (primary)
            calEnabled.clear(); calTargets.clear(); calAmbiguous.clear(); calDefault = null; calFallback = null;
            return c;
        }
    }

    private boolean useCalendars() { return !calEnabled.isEmpty(); }

    /** A named / default phone calendar that is gone or not writable → Google primary, with a short note on the card. */
    private void checkPhoneCalendars() {
        boolean any = GCalLogic.isDevice(calDefault);
        for (GCalLogic.Cal t : calTargets) if (GCalLogic.isDevice(t)) any = true;
        if (!any) return;
        java.util.Set<String> ok = GCalStore.writableDeviceIds(this);
        if (GCalLogic.isDevice(calDefault) && !ok.contains(calDefault.id)) {
            calFallback = calDefault.label();
            calDefault = new GCalLogic.Cal(GCalLogic.PRIMARY, "", "", true);
        }
        if (calTargets.isEmpty()) return;
        GCalLogic.Resolved r = GCalLogic.resolveDevice(calTargets, ok);
        if (r.fellBackFrom != null) calFallback = r.fellBackFrom;
        calTargets.clear(); calTargets.addAll(r.targets);
    }

    /** The one phone calendar this meeting goes to, or null (Google). */
    private GCalLogic.Cal phoneTarget() {
        if (!useCalendars()) return null;
        List<GCalLogic.Cal> t = currentTargets();
        return t.size() == 1 && GCalLogic.isDevice(t.get(0)) ? t.get(0) : null;
    }

    /** Written through Calendar Provider: a named / default phone calendar of «יומנים» (guests = Attendees rows, invited by that calendar's sync). */
    private boolean writesToPhone() { return phoneTarget() != null; }

    /** ALWAYS the calendar the meeting goes to («יירשם ביומן משכ"ל»); primary Google stays «יומן גוגל». */
    private String meetingHeadline() {
        return useCalendars() ? GCalLogic.headline(currentTargets()) : CalQueueLogic.cardHeadline(false);
    }

    private List<GCalLogic.Cal> currentTargets() { return GCalLogic.targetsFor(calTargets, calDefault); }

    private void showCalendarChip(boolean editable) {
        if (!useCalendars()) return;
        TextView base = findViewById(R.id.chip);
        android.view.ViewGroup parent = (android.view.ViewGroup) base.getParent();
        calChip = new TextView(this);
        calChip.setTextSize(12); calChip.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        calChip.setPadding(base.getPaddingLeft(), base.getPaddingTop(), base.getPaddingRight(), base.getPaddingBottom());
        DestIcon.chip(calChip, DestIcon.Dest.CALENDAR); // the shared calendar icon, same as the card head
        LinearLayout wrap = new LinearLayout(this);
        wrap.setGravity(Gravity.CENTER); wrap.setMinimumHeight(InviteViews.dp(this, 48));
        wrap.addView(calChip, new LinearLayout.LayoutParams(-2, -2));
        parent.addView(wrap, parent.indexOfChild(base) + 1, new LinearLayout.LayoutParams(-2, -2));
        if (editable) wrap.setOnClickListener(v -> openCalendarMenu());
        updateCalChip(editable);
    }

    private void updateCalChip(boolean editable) {
        if (calChip == null) return;
        String t = !calAmbiguous.isEmpty() ? GCalLogic.CHIP_PICK : GCalLogic.chipText(currentTargets()) + (editable ? " ▾" : "");
        calChip.setText(t);
        calChip.setContentDescription(t);
        TextView head = findViewById(R.id.headline);
        if (head != null && calAmbiguous.isEmpty()) head.setText(meetingHeadline());
    }

    /** Tap the calendar chip: pick the calendar for this meeting before it is saved (one tap + one choice). */
    private void openCalendarMenu() {
        if (calChip == null || committed || cardClosed) return;
        ui.removeCallbacks(commit);
        if (meetingBarAnim != null) meetingBarAnim.cancel();
        android.widget.PopupMenu m = new android.widget.PopupMenu(this, calChip);
        for (int i = 0; i < calEnabled.size(); i++) m.getMenu().add(0, i, i, calEnabled.get(i).label());
        m.setOnMenuItemClickListener(it -> {
            calTargets.clear(); calTargets.add(calEnabled.get(it.getItemId())); calAmbiguous.clear();
            updateCalChip(true);
            renderInvites();   // same guests for any calendar; the strips follow the new choice (e.g. the orange setting-off line)
            persistMeetingDraft();
            return true;
        });
        m.setOnDismissListener(pm -> { if (!committed && !cardClosed) restartMeetingCountdown(); });
        m.show();
    }

    private void restartMeetingCountdown() {
        android.widget.ProgressBar bar = findViewById(R.id.countdown);
        if (bar == null) return;
        ui.removeCallbacks(commit);
        meetingBarAnim = android.animation.ObjectAnimator.ofInt(bar, "progress", (int) UNDO_MS, 0).setDuration(UNDO_MS);
        meetingBarAnim.start();
        ui.postDelayed(commit, UNDO_MS);
    }

    /** Capture a durable draft as soon as we know it is a meeting — survives leave-before-card. */
    private String draftId;
    private void armMeetingDraft() {
        draftId = BabiTkJson.newClientId();
        pendingMeeting = true;
        committed = false;
    }
    private void dropDraft() {
        pendingMeeting = false; draftId = null; jobClientId = null;
        UndoDraft.clear(getApplicationContext());
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req == REQ_WA) {
            if (waLeft) finishWaShare();
            return;
        }
        if (req == REQ_SPEECH) {
            ArrayList<String> r = data == null ? null : data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (res != RESULT_OK || r == null || r.isEmpty()) { done(null); return; }
            remember(SilenceDetector.hypotheses(r, ""));
            handleSpoken(r.get(0));
        } else if (req == REQ_AUTH) {
            // Legacy consent path no longer inserts directly — CalQueue waits for Settings sign-in.
            awaitingConsent = false;
            if (res == RESULT_OK) {
                CalQueue.onGoogleAuthorized(getApplicationContext());
                if (!cardClosed) done(CalQueueLogic.ENQUEUED_TOAST);
            } else if (!cardClosed) done("לא אושרה גישה ליומן – הפגישה ממתינה במכשיר");
        }
    }

    private boolean cardClosed, awaitingConsent;
    private final Runnable closeCard = () -> { if (!cardClosed) done(null); };
    private String jobClientId;

    private void persistMeetingDraft() {
        if (!pendingMeeting || committed || draftId == null || parsed == null) return;
        List<String> emails = InviteFlow.attendees(invitees);
        if (useCalendars()) {
            GCalLogic.Cal phone = phoneTarget();
            if (phone != null) {
                UndoDraft.saveMeeting(getApplicationContext(), draftId, CalQueueLogic.ROUTE_DEVICE, parsed, spoken, emails,
                    java.util.Collections.singletonList(phone.id), java.util.Collections.singletonList(phone.label()));
                return;
            }
            List<GCalLogic.Cal> w = GCalLogic.writeOrder(currentTargets());
            UndoDraft.saveMeeting(getApplicationContext(), draftId, CalQueueLogic.ROUTE_GOOGLE, parsed, spoken, emails,
                GCalLogic.ids(w), GCalLogic.labels(w));
            return;
        }
        UndoDraft.saveMeeting(getApplicationContext(), draftId, CalQueueLogic.ROUTE_GOOGLE, parsed, spoken, emails, null, null);
    }

    private void enqueueMeeting(boolean attendeesReady) {
        if (draftId == null || parsed == null) return;
        UndoDraft.clear(getApplicationContext());
        String route = CalQueueLogic.ROUTE_GOOGLE; // a phone calendar of «יומנים» is enqueued below with its own route
        List<String> emails = attendeesReady ? InviteFlow.attendees(invitees) : new ArrayList<>();
        jobClientId = draftId;
        if (useCalendars()) {
            GCalLogic.Cal phone = phoneTarget();
            if (phone != null) {
                // one named phone calendar: Calendar Provider only, never also Google; the guests go in as Attendees rows (that calendar's sync sends the invitation)
                CalQueue.enqueue(getApplicationContext(), draftId, CalQueueLogic.ROUTE_DEVICE, parsed, spoken, emails, attendeesReady,
                    java.util.Collections.singletonList(phone.id), java.util.Collections.singletonList(phone.label()));
                return;
            }
            // calendar(s) fixed now and stored in the queue item(s); primary first, one item per calendar
            List<GCalLogic.Cal> w = GCalLogic.writeOrder(currentTargets());
            CalQueue.enqueue(getApplicationContext(), draftId, route, parsed, spoken, emails, attendeesReady, GCalLogic.ids(w), GCalLogic.labels(w));
            return;
        }
        CalQueue.enqueue(getApplicationContext(), draftId, route, parsed, spoken, emails, attendeesReady);
    }

    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    private static final long UNDO_MS = CardFlow.UNDO_MS;
    private String pendingId, pendingBody; private boolean committed, pendingMeeting;

    private final List<InviteFlow.Invitee> invitees = new ArrayList<>();
    private List<String> inviteQueries = new ArrayList<>();
    private boolean pickerMode;

    private boolean chooserOpen;
    private Classifier.Result chooserFor;
    private final Runnable chooserExpire = () -> chooseRoute(RouteChooser.DEFAULT);

    /** «לאן לשלוח?»: only for a guessed note with no date and no contact. Silence = BabiTk note, as before. */
    private void showChooser(Classifier.Result c) {
        chooserOpen = true; chooserFor = c;
        setFinishOnTouchOutside(false);
        setContentView(R.layout.card_chooser);
        getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        ((TextView) findViewById(R.id.headline)).setText(RouteChooser.TITLE);
        ((TextView) findViewById(R.id.summary)).setText("\u201C" + (spoken == null ? c.stripped : spoken.trim()) + "\u201D");
        ((TextView) findViewById(R.id.hint)).setText(RouteChooser.DEFAULT_HINT);
        LinearLayout box = findViewById(R.id.choices);
        LinearLayout row = null;
        java.util.List<RouteChooser.Choice> list = RouteChooser.choices(Core.whatsAppEnabled(this));
        for (int i = 0; i < list.size(); i++) {
            if (i % RouteChooser.perRow(list.size()) == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER);
                box.addView(row, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            }
            row.addView(chooserCircle(list.get(i), RouteChooser.circleDp(list.size())), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        findViewById(R.id.cancel).setOnClickListener(v -> {
            chooserOpen = false; ui.removeCallbacks(chooserExpire); done(RouteChooser.CANCELLED);
        });
        android.widget.ProgressBar bar = findViewById(R.id.countdown);
        bar.setMax((int) RouteChooser.TIMEOUT_MS);
        android.animation.ObjectAnimator.ofInt(bar, "progress", (int) RouteChooser.TIMEOUT_MS, 0).setDuration(RouteChooser.TIMEOUT_MS).start();
        ui.removeCallbacks(chooserExpire);
        ui.postDelayed(chooserExpire, RouteChooser.TIMEOUT_MS);
    }

    private View chooserCircle(RouteChooser.Choice choice, int circleDp) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = InviteViews.dp(this, 6);
        cell.setPadding(pad, pad, pad, pad);
        android.widget.ImageView iv = new android.widget.ImageView(this);
        iv.setImageResource(DestIcon.round(RouteChooser.dest(choice)));
        iv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int size = InviteViews.dp(this, circleDp);
        cell.addView(iv, new LinearLayout.LayoutParams(size, size));
        if (choice == RouteChooser.DEFAULT) {
            android.graphics.drawable.GradientDrawable ring = new android.graphics.drawable.GradientDrawable();
            ring.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            ring.setStroke(InviteViews.dp(this, 3), 0xFF8E3BD9);
            iv.setBackground(ring);
            int in = InviteViews.dp(this, 5);
            iv.setPadding(in, in, in, in);
        }
        TextView t = new TextView(this);
        t.setText(RouteChooser.label(choice));
        t.setTextColor(0xFF2A1B7A);
        t.setTextSize(14);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tl.topMargin = InviteViews.dp(this, 4);
        cell.addView(t, tl);
        cell.setMinimumHeight(InviteViews.dp(this, 48));
        cell.setContentDescription(RouteChooser.label(choice));
        cell.setOnClickListener(v -> chooseRoute(choice));
        return cell;
    }

    /** Tap, timeout, or leaving the card: route the same text to the chosen destination with the normal flow. */
    private void chooseRoute(RouteChooser.Choice choice) {
        if (!chooserOpen || cardClosed) return;
        chooserOpen = false;
        ui.removeCallbacks(chooserExpire);
        setFinishOnTouchOutside(true);
        Classifier.Result r = RouteChooser.chosen(choice, chooserFor);
        if (choice == RouteChooser.Choice.WHATSAPP) { showWhatsApp(r); return; }
        routeClassified(r);
    }

    private void showMeeting() {
        inviteQueries = new ArrayList<>();
        JSONArray a = parsed.optJSONArray("invite");
        for (int i = 0; a != null && i < a.length(); i++) inviteQueries.add(a.optString(i));
        // v2.57: phone calendars get guests too (Attendees rows), so the names are looked up whatever the destination
        if (!InviteFlow.shouldResolve(inviteQueries, Core.sendInvites(this), true, writesToPhone())) {
            showMeetingCard(); return;
        }
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) { resolveInvites(); return; }
        if (!Core.prefs(this).getBoolean("contacts_jit_shown", false)) { showContactsSheet(); return; }
        noPermission();
    }

    private void noPermission() { for (String q : inviteQueries) invitees.add(InviteFlow.Invitee.noPermission(q)); showMeetingCard(); }

    private void resolveInvites() {
        final Context app = getApplicationContext();
        new Thread(() -> {
            List<ContactMatcher.Contact> all;
            try { all = ContactsCache.inviteContacts(app); } catch (Exception e) { all = new ArrayList<>(); }
            final List<InviteFlow.Invitee> r = new ArrayList<>();
            for (String q : inviteQueries) r.add(InviteFlow.Invitee.resolve(q, all));
            runOnUiThread(() -> { if (isFinishing() || cardClosed) return; invitees.addAll(r); showMeetingCard(); });
        }, "babisnap-contacts").start();
    }

    private void showContactsSheet() {
        Core.prefs(this).edit().putBoolean("contacts_jit_shown", true).apply();
        setContentView(R.layout.card_contacts);
        getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        ((TextView) findViewById(R.id.body)).setText(InviteFlow.jitBody(inviteQueries));
        findViewById(R.id.later).setOnClickListener(v -> noPermission());
        findViewById(R.id.allow).setOnClickListener(v -> {
            if (MainActivity.isBlocked(this, Manifest.permission.READ_CONTACTS)) {
                MainActivity.openAppInfo(this); noPermission(); return;
            }
            requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, REQ_CONTACTS);
        });
    }

    private void showMeetingCard() {
        JSONObject p = parsed;
        setContentView(R.layout.card_saved);
        getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        DestIcon.head(findViewById(R.id.check), DestIcon.Dest.CALENDAR);
        ((TextView) findViewById(R.id.headline)).setText(meetingHeadline());
        TextView chip = findViewById(R.id.chip); chip.setText("פגישה");
        DestIcon.chip(chip, DestIcon.Dest.CALENDAR);
        ((TextView) findViewById(R.id.summary)).setText(CardText.meeting(p.optString("title"), p.optInt("d"), p.optInt("m"), p.optInt("y"),
            p.optInt("hour"), p.optInt("minute"), p.optBoolean("timeDefaulted"), p.optBoolean("allDay"), p.optString("location", "")));
        calChip = null;
        if (InviteFlow.needsPicker(invitees)) { showCalendarChip(false); startPickers(); return; }
        showCalendarChip(true);
        renderInvites();
        android.widget.ProgressBar bar = findViewById(R.id.countdown);
        pendingMeeting = true;
        persistMeetingDraft();
        findViewById(R.id.undo).setOnClickListener(v -> {
            ui.removeCallbacks(commit); if (meetingBarAnim != null) meetingBarAnim.cancel(); dropDraft(); done("בוטל – לא נרשם ביומן");
        });
        if (calChip != null && !calAmbiguous.isEmpty()) {
            // a name fitted two calendars: wait for the choice (the countdown starts after it); leaving the card saves to the default
            calChip.post(this::openCalendarMenu);
            return;
        }
        meetingBarAnim = android.animation.ObjectAnimator.ofInt(bar, "progress", (int) UNDO_MS, 0).setDuration(UNDO_MS);
        meetingBarAnim.start();
        ui.postDelayed(commit, UNDO_MS);
    }

    private void startPickers() {
        pickerMode = true; committed = true;
        findViewById(R.id.countdown).setVisibility(View.GONE);
        findViewById(R.id.undo).setVisibility(View.GONE);
        renderInvites();
        // Persist immediately (attendees filled in when picker ends).
        enqueueMeeting(false);
        armPickerTimeout();
    }

    private final Runnable pickerTimeout = this::finishInvites;
    private void armPickerTimeout() { ui.removeCallbacks(pickerTimeout); if (!awaitingConsent) ui.postDelayed(pickerTimeout, InviteFlow.PICKER_TIMEOUT_MS); }

    private void pick(InviteFlow.Invitee i, ContactMatcher.Match m) {
        if (cardClosed) return;
        i.chosen = m; i.decided = true;
        renderInvites();
        if (InviteFlow.nextPicker(invitees) != null) { armPickerTimeout(); return; }
        ui.removeCallbacks(pickerTimeout);
        ui.postDelayed(pickerTimeout, 1200);
    }

    private void finishInvites() {
        if (jobClientId != null) CalQueue.setAttendees(getApplicationContext(), jobClientId, InviteFlow.attendees(invitees));
        if (!awaitingConsent) done(CalQueueLogic.ENQUEUED_TOAST);
    }

    private void renderInvites() {
        LinearLayout box = findViewById(R.id.invites);
        box.removeAllViews();
        InviteFlow.Invitee cur = pickerMode ? InviteFlow.nextPicker(invitees) : null;
        int people = invitees.size();
        for (InviteFlow.Invitee i : invitees) {
            switch (i.kind) {
                case ONE: box.addView(InviteViews.strip(this, true, InviteFlow.okStrip(i.chosen), i.chosen.name)); break;
                case NONE: box.addView(InviteViews.strip(this, false, InviteFlow.noEmailStrip(i.query), null)); break;
                case NO_PERMISSION: box.addView(InviteViews.strip(this, false, InviteFlow.noPermissionStrip(i.query), null)); break;
                case MANY:
                    if (i == cur) box.addView(InviteViews.picker(this, i, people, m -> pick(i, m)));
                    else if (i.decided) box.addView(i.chosen != null ? InviteViews.strip(this, true, InviteFlow.sentStrip(i.chosen), i.chosen.name)
                        : InviteViews.strip(this, false, InviteFlow.skippedStrip(i.query), null));
                    break;
            }
        }
        if (calFallback != null) box.addView(InviteViews.strip(this, false, GCalLogic.deviceFallbackCardMessage(calFallback), null));
        if (InviteFlow.settingOffHint(inviteQueries, Core.sendInvites(this)))
            box.addView(InviteViews.strip(this, false, InviteFlow.SETTING_OFF_STRIP, null));
        box.setVisibility(box.getChildCount() > 0 ? View.VISIBLE : View.GONE);
    }

    private final Runnable commit = this::commitPending;

    private void showSaved(Classifier.Result c) {
        if (!RouteGate.toBabiTk(c.kind)) return;
        JSONObject p = parsed;
        try { if (!c.stripped.isEmpty() && !c.stripped.equals(Classifier.normalize(spoken))) p = Core.parse(this, c.stripped, true); }
        catch (Exception ignored) {}
        boolean noDate = p.optBoolean("dateDefaulted", true) && p.optBoolean("timeDefaulted", true);
        String date = noDate ? null : String.format(java.util.Locale.US, "%04d-%02d-%02d", p.optInt("y"), p.optInt("m"), p.optInt("d"));
        String time = p.optBoolean("timeDefaulted", true) || p.optBoolean("allDay", false) ? null : String.format(java.util.Locale.US, "%02d:%02d", p.optInt("hour"), p.optInt("minute"));
        String title = p.optString("titleFull", p.optString("title", "")).trim(); if (title.isEmpty()) title = spoken;
        pendingId = BabiTkJson.newClientId();
        // notes = full transcript; short-title normalization is done on the BabiTk server, not here.
        pendingBody = BabiTkJson.build(title, date, time, spoken, p.optString("location", ""), c.kind.api(), pendingId, spokenTags);

        setContentView(R.layout.card_saved);
        getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        boolean hasTok = BabiTk.hasToken(this);
        ((TextView) findViewById(R.id.headline)).setText(hasTok ? "נכנס למחברת ב-BabiTk · " + c.kind.he()
            : "נשמר במכשיר · " + c.kind.he() + "\n" + (BabiTk.needsRepair(this) ? "BabiTk " + BabiTk.NOT_CONNECTED : "BabiTk לא מחובר") + " – פתחו את BabiSnap ← הגדרות ← BabiTk");
        TextView chip = findViewById(R.id.chip); chip.setText(c.kind.he() + (spokenTags.isEmpty() ? "" : " · #" + String.join(" #", spokenTags)));
        DestIcon.head(findViewById(R.id.check), DestIcon.of(c.kind));
        DestIcon.chip(chip, DestIcon.of(c.kind));
        ((TextView) findViewById(R.id.summary)).setText(CardText.saved(title, date != null, p.optInt("d"), p.optInt("m"), p.optInt("y"), time, p.optString("location", "")));
        android.widget.ProgressBar bar = findViewById(R.id.countdown);
        UndoDraft.saveBabiTk(getApplicationContext(), pendingId, pendingBody);
        android.animation.ObjectAnimator.ofInt(bar, "progress", (int) UNDO_MS, 0).setDuration(UNDO_MS).start();
        findViewById(R.id.undo).setOnClickListener(v -> { ui.removeCallbacks(commit); pendingBody = null; UndoDraft.clear(getApplicationContext()); done("בוטל – לא נשלח ל-BabiTk"); });
        ui.postDelayed(commit, UNDO_MS);
    }

    private void commitPending() {
        if (committed) return;
        if (pendingMeeting) {
            committed = true; ui.removeCallbacks(commit);
            try { findViewById(R.id.undo).setVisibility(View.INVISIBLE); } catch (Exception ignored) {}
            enqueueMeeting(true);
            pendingMeeting = false;
            done(CalQueueLogic.ENQUEUED_TOAST);
            return;
        }
        if (pendingBody == null) return;
        if (BabiTkJson.isWhatsAppPayload(pendingBody)) { pendingBody = null; done("בוטל – לא נשלח לוואטסאפ"); return; }
        if (BabiTkJson.isCallPayload(pendingBody)) { pendingBody = null; done(CallDial.CANCELLED); return; }
        committed = true; ui.removeCallbacks(commit);
        UndoDraft.clear(getApplicationContext());
        BabiTk.enqueue(getApplicationContext(), pendingId, pendingBody);
        done(BabiTk.hasToken(this) ? null : (BabiTk.needsRepair(this) ? "BabiTk " + BabiTk.NOT_CONNECTED : "BabiTk לא מחובר") + ": הפריט נשמר במכשיר ויישלח אחרי חיבור (BabiSnap ← הגדרות ← BabiTk)");
    }

    @Override protected void onStop() {
        if (callAskingContacts || waAskingContacts) { super.onStop(); return; }
        if ((callConfirming || callPending) && !callDialed) cancelCall(CallDial.CANCELLED);
        if (chooserOpen) chooseRoute(RouteChooser.DEFAULT); // leaving an unanswered chooser saves the note, nothing is lost
        if (waHandedOff) waLeft = true;
        else if (waConfirming) runWaCommit();
        else if (waPending) cancelWhatsApp("בוטל – לא נשלח לוואטסאפ");
        if ((pendingBody != null || pendingMeeting) && !committed) commitPending();
        else if (pickerMode && !cardClosed && !awaitingConsent) finishInvites();
        super.onStop();
    }

    @Override protected void onResume() {
        super.onResume();
        if (waHandedOff && waLeft) finishWaShare();
    }

    /** Listening, a voice take, and the WhatsApp confirm card must not go dark or close on an outside tap. */
    private void keepScreenOn(boolean on) {
        Window w = getWindow();
        if (w == null) return;
        if (on) w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private void done(String msg) {
        chooserOpen = false; ui.removeCallbacks(chooserExpire);
        keepScreenOn(false);
        waGate.cancel();
        cardClosed = true; stopVoiceTake(); ui.removeCallbacks(closeCard); ui.removeCallbacks(commit); ui.removeCallbacks(pickerTimeout); ui.removeCallbacks(waExpire); ui.removeCallbacks(callExpire);
        if (waAnim != null) waAnim.cancel();
        stopCallFx();
        if (!waHandedOff) discardWa();
        if (msg != null) Toast.makeText(getApplicationContext(), msg, Toast.LENGTH_LONG).show();
        if (!isFinishing()) finish();
    }

    /** The recognizer owns the mic. A voice take starts only after the recipient is known. */
    private void startWaCaptureIfWanted() {}

    private void stopWaCapture() { if (waAudio != null) waAudio.stop(); }

    /** Release the temp file. Does not log the path or the transcript. */
    private void discardWa() {
        if (waUri != null) {
            try { revokeUriPermission(waUri, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) {}
            waUri = null;
        }
        if (waAudio != null) { waAudio.delete(); waAudio = null; }
    }

    private final Runnable waExpire = this::runWaCommit;

    private void runWaCommit() {
        if (!waConfirming || waCommit == null) return;
        Runnable go = waCommit;
        waConfirming = false;
        waCommit = null;
        ui.removeCallbacks(waExpire);
        if (waAnim != null) waAnim.cancel();
        go.run();
    }

    private void cancelWhatsApp(String toast) {
        if (waHandedOff) return;
        waGate.cancel();
        waPending = false;
        stopVoiceTake();
        ui.removeCallbacks(waExpire);
        if (waAnim != null) waAnim.cancel();
        discardWa();
        if (toast != null) done(toast);
    }

    private void showWhatsApp(Classifier.Result c) {
        stopWaCapture();
        waGate.begin();
        waText = c.stripped == null ? "" : c.stripped.trim();
        waPending = true; waHandedOff = false; waLeft = false; waConfirming = false; waGroup = false; waPerson = null; waCommit = null;
        pendingBody = null; pendingMeeting = false; committed = false;
        waCommand = WhatsAppRecipients.parse(spoken == null ? "" : spoken);
        waBody = WhatsAppRecipients.shownText(waCommand);
        if (waCommand.target == WhatsAppRecipients.Target.GROUP) {
            showWaGroup(waCommand.name, waCommand.body);
            return;
        }
        if (status != null) status.setText("מחפש איש קשר…");
        waAfterContacts = () -> {
            if (isFinishing() || cardClosed) return;
            resolveWaOffUi();
        };
        ensureWaContacts();
    }

    /**
     * Matching the spoken name against a large contact book can take seconds, so it runs on its own thread.
     * Only the result comes back to the UI thread, and only while this lookup is still the current one:
     * a cancel, a restart, a newer lookup or a closing screen makes the result stale and it is dropped.
     */
    private void resolveWaOffUi() {
        final int ticket = waGate.begin();
        final List<String> heardNow = new ArrayList<>(heard);
        final String spokenNow = spoken;
        final List<WhatsAppRecipients.Contact> book = new ArrayList<>(waContacts);
        if (status != null) status.setText("מחפש איש קשר…");
        new Thread(() -> {
            WhatsAppRecipients.Resolution found;
            try { found = WhatsAppRecipients.resolveHeard(heardNow, spokenNow, book); }
            catch (RuntimeException e) { found = null; }
            final WhatsAppRecipients.Resolution result = found;
            runOnUiThread(() -> {
                if (!waLookupLive(ticket)) return;
                applyWaResolution(result);
            });
        }, "babisnap-wa-resolve").start();
    }

    private boolean waLookupLive(int ticket) {
        return waGate.valid(ticket) && !isFinishing() && !isDestroyed() && !cardClosed && waPending && !waHandedOff;
    }

    /** UI thread. A name said without ל («וואטסאפ תמרי מה שלומך») was already tried against the contacts. */
    private void applyWaResolution(WhatsAppRecipients.Resolution resolved) {
        if (resolved == null || resolved.command.target != WhatsAppRecipients.Target.PERSON || resolved.command.name.isEmpty()) {
            showWaChooser(WhatsAppRecipients.search(waContacts, ""), true);
            return;
        }
        waCommand = resolved.command;
        waBody = WhatsAppRecipients.shownText(waCommand);
        WhatsAppRecipients.Matches hits = resolved.matches;
        if (hits.one()) showWaDirect(hits.hits.get(0), waBody);
        else if (hits.code == WhatsAppRecipients.MatchCode.MANY) showWaChooser(hits.hits, false);
        else showWaChooser(WhatsAppRecipients.search(waContacts, ""), true);
    }

    /** READ_CONTACTS is already in the manifest for invites. Ask only when it is still missing. */
    private void ensureWaContacts() {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
            loadWaContacts();
            return;
        }
        if (MainActivity.isBlocked(this, Manifest.permission.READ_CONTACTS)) {
            MainActivity.openAppInfo(this);
            waContacts.clear();
            if (waAfterContacts != null) waAfterContacts.run();
            return;
        }
        showWaContactsSheet();
    }

    /** Same permission card the meeting invite uses. */
    private void showWaContactsSheet() {
        setContentView(R.layout.card_contacts);
        getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        ((TextView) findViewById(R.id.body)).setText("כדי למצוא את הנמען בוואטסאפ צריך גישה לאנשי הקשר בטלפון. המספר לא נשמר ולא נשלח.");
        findViewById(R.id.later).setOnClickListener(v -> {
            waContacts.clear();
            if (waAfterContacts != null) waAfterContacts.run();
        });
        findViewById(R.id.allow).setOnClickListener(v -> {
            if (MainActivity.isBlocked(this, Manifest.permission.READ_CONTACTS)) {
                MainActivity.openAppInfo(this);
                waContacts.clear();
                if (waAfterContacts != null) waAfterContacts.run();
                return;
            }
            waAskingContacts = true;
            requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, REQ_CONTACTS);
        });
    }

    private void loadWaContacts() {
        final Context app = getApplicationContext();
        final int ticket = waGate.current();
        new Thread(() -> {
            List<WhatsAppRecipients.Contact> list;
            try { list = ContactsCache.whatsAppContacts(() -> WhatsAppContacts.load(app)); }
            catch (Exception e) { list = new ArrayList<>(); }
            final List<WhatsAppRecipients.Contact> ready = list;
            runOnUiThread(() -> {
                if (isFinishing() || cardClosed || !waGate.valid(ticket)) return;
                waContacts.clear();
                waContacts.addAll(ready);
                if (waAfterContacts != null) waAfterContacts.run();
            });
        }, "babisnap-wa-contacts").start();
    }

    /** Picker only: outside taps must not dismiss the dialog, and the keyboard stays down until search is tapped. */
    private void preparePickerWindow() {
        setFinishOnTouchOutside(false);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN
            | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    }

    private void showWaChooser(List<WhatsAppRecipients.Contact> people, boolean search) {
        waConfirming = false;
        waGroup = false;
        waPerson = null;
        waCommit = null;
        ui.removeCallbacks(waExpire);
        if (waAnim != null) waAnim.cancel();
        paintWaCard(search ? "וואטסאפ · בחירת נמען" : "וואטסאפ · כמה אנשי קשר", "וואטסאפ",
            waBody.isEmpty() ? "אין טקסט" : waBody, false);
        preparePickerWindow();
        LinearLayout box = findViewById(R.id.invites);
        box.removeAllViews();
        findViewById(R.id.undo).setVisibility(View.GONE);
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED)
            box.addView(InviteViews.strip(this, false, "בלי הרשאת אנשי קשר אי אפשר למצוא נמען", null));
        String spoken = !search && waCommand != null ? waCommand.name : "";
        box.addView(InviteViews.peoplePicker(this, "למי לפתוח וואטסאפ?", spoken, people,
            p -> p.pretty(),
            person -> showWaDirect(person, waBody),
            () -> cancelWhatsApp("בוטל – לא נשלח לוואטסאפ"),
            "פתח וואטסאפ בלי נמען",
            this::showWaPlain));
        box.setVisibility(View.VISIBLE);
    }

    /** One contact. Transcript opens the text card. Voice records first. Both offers the two buttons. */
    private void showWaDirect(WhatsAppRecipients.Contact person, String body) {
        waGroup = false;
        waPerson = person;
        waGroupName = "";
        waBody = body == null ? "" : body;
        waText = waBody;
        WhatsAppLogic.Mode mode = Core.whatsAppMode(this);
        if (WhatsAppLogic.afterMatch(mode) == WhatsAppLogic.AfterMatch.RECORD) {
            beginVoiceTake();
            return;
        }
        showTranscriptCard(mode == WhatsAppLogic.Mode.BOTH);
    }

    private void showTranscriptCard(boolean choice) {
        paintWaCard(WhatsAppRecipients.cardHeadline(waPerson), waPerson != null && !waPerson.pretty().isEmpty() ? waPerson.pretty() : "וואטסאפ",
            waBody.isEmpty() ? "אין טקסט" : waBody, true);
        if (choice) addWaChoiceButtons();
        waCommit = this::openDirectChat;
    }

    private void addWaChoiceButtons() {
        LinearLayout actions = findViewById(R.id.call_actions);
        actions.removeAllViews();
        actions.addView(waButton(WhatsAppLogic.BTN_SEND_TEXT, v -> runWaCommit()));
        actions.addView(waButton(WhatsAppLogic.BTN_RECORD, v -> {
            stopVoiceTake();
            ui.removeCallbacks(waExpire);
            if (waAnim != null) waAnim.cancel();
            waConfirming = false;
            beginVoiceTake();
        }));
        actions.setVisibility(View.VISIBLE);
    }

    private TextView waButton(String label, View.OnClickListener tap) {
        TextView button = new TextView(this);
        button.setText(label);
        button.setContentDescription(label);
        button.setGravity(Gravity.CENTER);
        button.setTextColor(0xFFFFFFFF);
        button.setTextSize(15);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        int h = InviteViews.dp(this, 48);
        button.setMinHeight(h);
        button.setMinimumHeight(h);
        button.setBackgroundResource(R.drawable.pill_purple);
        button.setOnClickListener(tap);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = InviteViews.dp(this, 8);
        button.setLayoutParams(lp);
        return button;
    }

    /** MediaRecorder only, after speech recognition has finished and the contact is known. */
    private void beginVoiceTake() {
        stopVoiceTake();
        waRecording = true;
        waConfirming = false;
        ui.removeCallbacks(waExpire);
        if (waAnim != null) waAnim.cancel();
        String who = waPerson == null ? "" : waPerson.label();
        paintWaCard("וואטסאפ · מקליט קול", who.isEmpty() ? "וואטסאפ" : who,
            "ההקלטה נעצרת אחרי שקט קצר", false);
        LinearLayout actions = findViewById(R.id.call_actions);
        actions.removeAllViews();
        actions.addView(waButton(WhatsAppLogic.BTN_STOP, v -> finishVoiceTake()));
        actions.setVisibility(View.VISIBLE);
        beepThenRecord();
    }

    private void beepThenRecord() {
        try {
            android.media.ToneGenerator tone = new android.media.ToneGenerator(android.media.AudioManager.STREAM_NOTIFICATION, 80);
            tone.startTone(android.media.ToneGenerator.TONE_PROP_BEEP, 160);
            ui.postDelayed(() -> { try { tone.release(); } catch (RuntimeException ignored) {} }, 400);
        } catch (RuntimeException ignored) {}
        ui.postDelayed(startVoiceRecorder, 450);
    }

    private final Runnable startVoiceRecorder = this::runVoiceRecorder;
    private final Runnable voiceTick = this::runVoiceTick;

    private void runVoiceRecorder() {
        if (!waRecording || isFinishing() || cardClosed) return;
        if (waAudio == null) waAudio = new WhatsAppCapture();
        if (!waAudio.start(this)) {
            voiceFailed();
            return;
        }
        waRecStart = android.os.SystemClock.elapsedRealtime();
        waQuietMs = 0;
        ui.postDelayed(voiceTick, 250);
    }

    private void runVoiceTick() {
        if (!waRecording || waAudio == null || !waAudio.isRecording()) return;
        long now = android.os.SystemClock.elapsedRealtime();
        waQuietMs = WhatsAppLogic.quietAfter(waQuietMs, waAudio.maxAmplitude(), 250);
        if (WhatsAppLogic.voiceShouldStop(now - waRecStart, waQuietMs, false)) finishVoiceTake();
        else ui.postDelayed(voiceTick, 250);
    }

    private void finishVoiceTake() {
        boolean was = waRecording;
        stopVoiceTake();
        if (!was) return;
        if (waAudio != null) waAudio.stop();
        if (waAudio != null && waAudio.ready()) showVoiceCard();
        else voiceFailed();
    }

    private void voiceFailed() {
        stopVoiceTake();
        Toast.makeText(this, WhatsAppLogic.RECORD_FAILED, Toast.LENGTH_LONG).show();
        if (waAudio != null) { waAudio.delete(); waAudio = null; }
        showTranscriptCard(false);
    }

    private void showVoiceCard() {
        String who = waPerson == null ? "" : waPerson.label();
        paintWaCard(WhatsAppRecipients.cardHeadline(waPerson), who.isEmpty() ? "וואטסאפ" : who,
            "קובץ שמע מוכן. בוואטסאפ לוחצים שלח", true);
        waCommit = this::openVoiceChat;
    }

    private void stopVoiceTake() {
        waRecording = false;
        ui.removeCallbacks(startVoiceRecorder);
        ui.removeCallbacks(voiceTick);
    }

    /** Attach the file to the private chat. A failed jid opens WhatsApp's own picker with the same file. */
    private void openVoiceChat() {
        if (!waPending || waHandedOff || waPerson == null || waAudio == null || !waAudio.ready()) {
            openDirectChat();
            return;
        }
        ui.removeCallbacks(waExpire);
        if (waAnim != null) waAnim.cancel();
        String pkg = WhatsAppShare.resolvePackage(this);
        String jid = WhatsAppRecipients.contactJid(waPerson.digits());
        if (pkg == null) {
            Toast.makeText(this, "וואטסאפ לא מותקן במכשיר", Toast.LENGTH_LONG).show();
            return;
        }
        WhatsAppShare.VoiceShare aimed = WhatsAppShare.voiceToJid(this, pkg, waAudio.file(), waAudio.mime(), jid);
        waUri = aimed.uri;
        try { grantUriPermission(pkg, aimed.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION); }
        catch (RuntimeException ignored) {}
        if (jid != null && startWa(aimed.intent)) return;
        WhatsAppShare.VoiceShare picker = WhatsAppShare.voiceToJid(this, pkg, waAudio.file(), waAudio.mime(), null);
        waUri = picker.uri;
        if (startWa(picker.intent)) return;
        Toast.makeText(this, "וואטסאפ לא נפתח", Toast.LENGTH_LONG).show();
    }

    /** Group name on the meeting card. WhatsApp's own forward picker is where the group is searched. */
    private void showWaGroup(String name, String body) {
        waGroup = true;
        waPerson = null;
        waGroupName = name == null ? "" : name.trim();
        waBody = body == null ? "" : body;
        waText = waBody;
        paintWaCard(WhatsAppRecipients.groupCardHeadline(waGroupName), waGroupName.isEmpty() ? "קבוצה" : waGroupName,
            waBody.isEmpty() ? "אין טקסט" : waBody, true);
        if (!waGroupName.isEmpty()) {
            copyGroupName(waGroupName);
            LinearLayout box = findViewById(R.id.invites);
            box.removeAllViews();
            box.addView(InviteViews.strip(this, true, "«" + waGroupName + "» הועתק. הדביקו בחיפוש של וואטסאפ", waGroupName));
            box.setVisibility(View.VISIBLE);
        }
        waCommit = this::openGroupShare;
    }

    private void showWaPlain() {
        waGroup = true;
        waPerson = null;
        waGroupName = "";
        paintWaCard(WhatsAppRecipients.plainCardHeadline(), "וואטסאפ", waBody.isEmpty() ? "אין טקסט" : waBody, true);
        waCommit = this::openGroupShare;
    }

    private void copyGroupName(String name) {
        if (name == null || name.trim().isEmpty()) return;
        try {
            android.content.ClipboardManager clips = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (clips != null) clips.setPrimaryClip(android.content.ClipData.newPlainText("קבוצה", name.trim()));
        } catch (RuntimeException ignored) {}
    }

    /** The saved-card used for a meeting and for a BabiTk item. Undo text stays the layout's «ביטול (Undo)». */
    private void paintWaCard(String headline, String chipText, String summary, boolean counting) {
        setFinishOnTouchOutside(false);
        keepScreenOn(true);
        setContentView(R.layout.card_saved);
        getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        DestIcon.head(findViewById(R.id.check), DestIcon.Dest.WHATSAPP);
        ((TextView) findViewById(R.id.headline)).setText(headline);
        TextView chip = findViewById(R.id.chip);
        chip.setText(chipText);
        DestIcon.chip(chip, DestIcon.Dest.WHATSAPP);
        ((TextView) findViewById(R.id.summary)).setText(summary);
        findViewById(R.id.undo).setOnClickListener(v -> cancelWhatsApp("בוטל – לא נשלח לוואטסאפ"));
        if (!counting) {
            waConfirming = false;
            findViewById(R.id.countdown).setVisibility(View.GONE);
            return;
        }
        waConfirming = true;
        android.widget.ProgressBar bar = findViewById(R.id.countdown);
        bar.setMax((int) UNDO_MS);
        bar.setProgress((int) UNDO_MS);
        if (waAnim != null) waAnim.cancel();
        waAnim = android.animation.ObjectAnimator.ofInt(bar, "progress", (int) UNDO_MS, 0).setDuration(UNDO_MS);
        waAnim.start();
        ui.removeCallbacks(waExpire);
        ui.postDelayed(waExpire, UNDO_MS);
    }

    /** WhatsApp's own forward picker. The group name is already on the clipboard for its search. */
    private void openGroupShare() {
        if (!waPending || waHandedOff) return;
        ui.removeCallbacks(waExpire);
        if (waAnim != null) waAnim.cancel();
        copyGroupName(waGroupName);
        String text = waBody == null ? "" : waBody;
        Intent intent = WhatsAppShare.groupPicker(this, text);
        if (intent != null && startWa(intent)) { discardWa(); return; }
        Toast.makeText(this, "וואטסאפ לא מותקן במכשיר", Toast.LENGTH_LONG).show();
    }

    /** Open the private chat with the text filled in. WhatsApp sends only after the user taps Send. */
    private void openDirectChat() {
        if (!waPending || waHandedOff || waPerson == null) return;
        ui.removeCallbacks(waExpire);
        if (waAnim != null) waAnim.cancel();
        String pkg = WhatsAppShare.resolvePackage(this);
        String digits = waPerson.digits();
        String jid = WhatsAppRecipients.contactJid(digits);
        String text = waBody == null ? "" : waBody;
        if (pkg != null && jid != null && startWa(WhatsAppShare.textToJid(pkg, jid, text))) {
            discardWa();
            return;
        }
        if (digits != null && !digits.isEmpty()
                && (startWa(WhatsAppShare.waMe(pkg, digits, text)) || startWa(WhatsAppShare.waMe(null, digits, text)))) {
            discardWa();
            return;
        }
        Toast.makeText(this, pkg == null ? "וואטסאפ לא מותקן במכשיר" : "וואטסאפ לא נפתח", Toast.LENGTH_LONG).show();
    }

    private boolean startWa(Intent intent) {
        waHandedOff = true;
        waPending = false;
        try {
            startActivityForResult(intent, REQ_WA);
            Toast.makeText(getApplicationContext(), "נפתח בוואטסאפ", Toast.LENGTH_LONG).show();
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            waHandedOff = false;
            waPending = true;
            return false;
        }
    }

    private void finishWaShare() {
        waHandedOff = false;
        waPending = false;
        waLeft = false;
        discardWa();
        done(null);
    }

    private final Runnable callExpire = this::runCallCommit;

    private void runCallCommit() {
        if (!callConfirming) return;
        placeCall(CallDial.Moment.TIMEOUT);
    }

    /** Drop the call card. A null toast does not finish — onNewIntent is about to listen again. */
    private void cancelCall(String toast) {
        if (callDialed) return;
        callPending = false;
        callConfirming = false;
        ui.removeCallbacks(callExpire);
        stopCallFx();
        callPerson = null;
        if (toast != null) done(toast);
    }

    /** Immediate dial. Never enqueues a meeting or a BabiTk item. */
    private void showCall(Classifier.Result c) {
        discardWa();
        pendingBody = null;
        pendingMeeting = false;
        committed = false;
        callName = c.stripped == null ? "" : c.stripped.trim();
        callPerson = null;
        callDialed = false;
        callConfirming = false;
        if (callName.isEmpty()) { done(CallDial.NO_NAME); return; }
        callPending = true;
        callAfterContacts = () -> {
            if (isFinishing() || cardClosed) return;
            if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
                done(CallDial.NO_PERMISSION);
                return;
            }
            WhatsAppRecipients.Matches hits = CallDial.matchNames(callNames(), callContacts);
            callName = CallDial.heardName(callName, hits);
            if (hits.one()) showCallConfirm(hits.hits.get(0));
            else if (hits.code == WhatsAppRecipients.MatchCode.MANY) showCallPicker(hits.hits, false);
            else showCallPicker(new ArrayList<>(callContacts), true);
        };
        ensureCallContacts();
    }

    private void ensureCallContacts() {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
            loadCallContacts();
            return;
        }
        if (MainActivity.isBlocked(this, Manifest.permission.READ_CONTACTS)) {
            done(CallDial.NO_PERMISSION);
            return;
        }
        showCallContactsSheet();
    }

    private void showCallContactsSheet() {
        setContentView(R.layout.card_contacts);
        getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        ((TextView) findViewById(R.id.body)).setText("כדי לחייג לפי השם צריך גישה לאנשי הקשר בטלפון. המספר לא נשמר ולא נשלח.");
        findViewById(R.id.later).setOnClickListener(v -> {
            callContacts.clear();
            if (callAfterContacts != null) callAfterContacts.run();
        });
        findViewById(R.id.allow).setOnClickListener(v -> {
            if (MainActivity.isBlocked(this, Manifest.permission.READ_CONTACTS)) {
                done(CallDial.NO_PERMISSION);
                return;
            }
            callAskingContacts = true;
            requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, REQ_CONTACTS);
        });
    }

    private void loadCallContacts() {
        final Context app = getApplicationContext();
        new Thread(() -> {
            List<WhatsAppRecipients.Contact> list;
            try { list = ContactsCache.callContacts(() -> WhatsAppContacts.load(app, false)); }
            catch (Exception e) { list = new ArrayList<>(); }
            final List<WhatsAppRecipients.Contact> ready = list;
            runOnUiThread(() -> {
                if (isFinishing() || cardClosed) return;
                callContacts.clear();
                callContacts.addAll(ready);
                if (callAfterContacts != null) callAfterContacts.run();
            });
        }, "babisnap-call-contacts").start();
    }


    private List<String> callNames() {
        List<String> names = new ArrayList<>();
        for (String h : heard) {
            String n = CallDial.nameOf(Classifier.normalize(h));
            if (!n.isEmpty() && !names.contains(n)) names.add(n);
        }
        if (names.isEmpty() && callName != null && !callName.isEmpty()) names.add(callName);
        return names;
    }

    private void showCallPicker(List<WhatsAppRecipients.Contact> people, boolean search) {
        callConfirming = false;
        callPerson = null;
        ui.removeCallbacks(callExpire);
        stopCallFx();
        paintCallCard(search ? "שיחה · בחירת איש קשר" : "שיחה · כמה אנשי קשר", "שמעתי «" + callName + "»", false);
        preparePickerWindow();
        LinearLayout box = findViewById(R.id.invites);
        box.removeAllViews();
        findViewById(R.id.undo).setVisibility(View.GONE);
        box.addView(InviteViews.peoplePicker(this, CallDial.PICK, search ? "" : callName, people,
            p -> "\u2066" + CallDial.mask(CallDial.chooseRaw(p)) + "\u2069",
            this::showCallConfirm,
            () -> cancelCall(CallDial.CANCELLED),
            null, null));
        box.setVisibility(View.VISIBLE);
    }

    private void showCallConfirm(WhatsAppRecipients.Contact person) {
        callPerson = person;
        boolean direct = CallDial.effective(directPref(), callPhoneGranted());
        paintCallCard(CallDial.headline(person, direct), CallDial.summary(person, direct), true);
        ui.removeCallbacks(callExpire);
        ui.postDelayed(callExpire, CallDial.CONFIRM_MS);
    }

    private boolean directPref() { return CallDial.directPref(Core.prefs(this)); }

    private boolean callPhoneGranted() {
        return checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * The same saved card as a meeting. Actions come from {@link CallDial#actions()}
     * so a later "וואטסאפ" voice button is another entry, not a new layout.
     */
    private void paintCallCard(String headline, String summary, boolean counting) {
        setFinishOnTouchOutside(true);
        setContentView(R.layout.card_saved);
        getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        DestIcon.head(findViewById(R.id.check), DestIcon.Dest.CALL);
        ((TextView) findViewById(R.id.headline)).setText(headline);
        TextView chip = findViewById(R.id.chip);
        chip.setText("שיחה");
        DestIcon.chip(chip, DestIcon.Dest.CALL);
        ((TextView) findViewById(R.id.summary)).setText(summary);
        TextView undo = findViewById(R.id.undo);
        undo.setText("ביטול");
        undo.setOnClickListener(v -> cancelCall(CallDial.CANCELLED));
        LinearLayout actions = findViewById(R.id.call_actions);
        actions.removeAllViews();
        if (!counting) {
            callConfirming = false;
            actions.setVisibility(View.GONE);
            findViewById(R.id.countdown).setVisibility(View.GONE);
            return;
        }
        callConfirming = true;
        undo.setVisibility(View.GONE);
        // Incoming-call layout: answer and hang-up on opposite sides of the card.
        LinearLayout pair = new LinearLayout(this);
        pair.setOrientation(LinearLayout.HORIZONTAL);
        pair.setGravity(Gravity.CENTER_VERTICAL);
        for (CallDial.Action action : CallDial.actions()) {
            View dial = InviteViews.roundAction(this, action.label, InviteViews.DIAL_GREEN, R.drawable.ic_dial_answer,
                v -> onCallAction(action));
            dial.setTag(action.name());
            pair.addView(dial);
        }
        pair.addView(new View(this), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        View cancel = InviteViews.roundAction(this, "ביטול", InviteViews.CANCEL_RED, R.drawable.ic_dial_hangup,
            v -> cancelCall(CallDial.CANCELLED));
        pair.addView(cancel);
        LinearLayout.LayoutParams row = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        row.topMargin = InviteViews.dp(this, 12);
        actions.addView(pair, row);
        actions.setVisibility(View.VISIBLE);
        startCallFx();
    }

    /**
     * Animated countdown (design A): a ring around the phone icon with the seconds inside.
     * Drawing only; the call still fires from {@link #callExpire} after {@link CallDial#CONFIRM_MS}.
     */
    private void startCallFx() {
        stopCallFx();
        boolean reduced = CountdownMath.reducedMotion(android.provider.Settings.Global.getFloat(
            getContentResolver(), android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f));
        View check = findViewById(R.id.check);
        ViewGroup root = (ViewGroup) check.getParent();
        check.setVisibility(View.GONE);
        callRing = new CallCountdownView(this);
        root.addView(callRing, root.indexOfChild(check), new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        // Design A: the ring is the only countdown; the plain bar is hidden.
        findViewById(R.id.countdown).setVisibility(View.GONE);
        callRing.start(CallDial.CONFIRM_MS, reduced);
    }

    private void stopCallFx() {
        if (callRing != null) callRing.stop();
    }

    /** «חייג» uses the same decision as the countdown. A later WhatsApp voice action gets its own branch. */
    private void onCallAction(CallDial.Action action) {
        if (action == CallDial.Action.DIAL) placeCall(CallDial.Moment.TAP);
    }

    /**
     * Timeout or «חייג». ACTION_CALL only when the settings switch is on and CALL_PHONE is granted.
     * Otherwise the dialer. The permission is never requested from this card.
     */
    private void placeCall(CallDial.Moment moment) {
        if (callDialed || callPerson == null) return;
        String tel = CallDial.tel(callPerson);
        CallDial.Handset how = CallDial.place(moment, directPref(), callPhoneGranted(), tel != null);
        callConfirming = false;
        callPending = false;
        ui.removeCallbacks(callExpire);
        stopCallFx();
        if (how == CallDial.Handset.NONE || tel == null) {
            done(tel == null ? CallDial.NO_NUMBER : CallDial.CANCELLED);
            return;
        }
        callDialed = true;
        String action = how == CallDial.Handset.CALL ? Intent.ACTION_CALL : Intent.ACTION_DIAL;
        try {
            startActivity(new Intent(action, Uri.parse(tel)));
            done(null);
        } catch (SecurityException e) {
            if (how == CallDial.Handset.CALL && openDialer(tel)) return;
            callDialed = false;
            done(CallDial.NO_DIALER);
        } catch (ActivityNotFoundException e) {
            if (how == CallDial.Handset.CALL && openDialer(tel)) return;
            callDialed = false;
            done(CallDial.NO_DIALER);
        }
    }

    private boolean openDialer(String tel) {
        try {
            startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse(tel)));
            done(null);
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            return false;
        }
    }
}
