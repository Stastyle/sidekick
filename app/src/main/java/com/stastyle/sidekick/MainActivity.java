package com.stastyle.sidekick;

import android.Manifest;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.method.PasswordTransformationMethod;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import com.stastyle.sidekick.kit.Brand;
import com.stastyle.sidekick.kit.Dialogs;
import com.stastyle.sidekick.kit.EdgeToEdge;
import com.stastyle.sidekick.kit.ListGroups;
import com.stastyle.sidekick.kit.NavBar;
import com.stastyle.sidekick.kit.Press;
import com.stastyle.sidekick.kit.Snack;

import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The three top-level pages: Live (record, transcript, insights), Meetings (saved ones) and Settings. */
public class MainActivity extends Activity implements LiveSession.Listener, SegmentCards.Host {
    private static final int REQUEST_PERMISSIONS = 21;
    private static final String[] LANGUAGES = {"auto", "he", "en", "both"};

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService background = Executors.newSingleThreadExecutor();
    private View[] pages;
    private ViewGroup nav;
    private int tab;
    private boolean resumed;

    // Live page
    private TextView status, timer, bannerTitle, bannerBody, actionText, emptyTitle, emptyBody, insightsEmptyBody, countInsights;
    private Button bannerAction;
    private ImageView bannerIcon, actionIcon;
    private ImageButton pause;
    private View banner, action, actionProgress, liveEmpty, insightsEmpty, transcriptPane, insightsPane;
    private WaveView wave;
    private RadioGroup liveTabs;
    private RadioButton tabInsights;
    private ScrollView transcriptScroll;
    private LinearLayout insightsBox;
    private TranscriptPane transcript;
    private final ArrayList<View> segCards = new ArrayList<>();
    private final ArrayList<Integer> segRevs = new ArrayList<>();
    private Meeting shown;
    private boolean stick = true;
    private ValueAnimator pulse;

    // Meetings page
    private LinearLayout meetingsList;
    private View meetingsEmpty, meetingsLoading;

    // Settings page
    private EditText keyField, liveModelField, analysisModelField, vocabField;
    private TextView testResult;
    private Button testButton;
    private CheckBox[] languageChips;
    private Switch insightsSwitch, factSwitch, searchSwitch;
    private boolean keyShown;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_main);
        EdgeToEdge.apply(findViewById(R.id.root));
        pages = new View[] {findViewById(R.id.page_live), findViewById(R.id.page_meetings), findViewById(R.id.page_settings)};
        nav = findViewById(R.id.nav);
        if (getResources().getConfiguration().screenWidthDp >= 560) {
            ViewGroup.LayoutParams lp = nav.getLayoutParams();
            lp.width = dp(420);
            nav.setLayoutParams(lp);
        }
        setupLive();
        setupMeetings();
        setupSettings();
        tab = state == null ? 0 : state.getInt("tab", 0);
        NavBar.bind(nav, tab, this::showTab);
        showTab(tab);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab", tab);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        showTab(0);
    }

    @Override
    protected void onStart() {
        super.onStart();
        LiveSession.add(this);
        renderLive(LiveSession.CH_ALL);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        handler.removeCallbacks(ticker);
        handler.post(ticker);
        consumeFinished();
        if (tab == 1) loadMeetings();
    }

    @Override
    protected void onPause() {
        resumed = false;
        handler.removeCallbacks(ticker);
        flushKey();
        super.onPause();
    }

    @Override
    protected void onStop() {
        LiveSession.remove(this);
        stopPulse();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        background.shutdown();
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (tab != 0) showTab(0);
        else super.onBackPressed();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void showTab(int index) {
        if (index != 2) hideKeyboard();
        tab = index;
        for (int i = 0; i < pages.length; i++) {
            boolean on = i == index;
            if (on && pages[i].getVisibility() != View.VISIBLE) {
                pages[i].setAlpha(0f);
                pages[i].animate().alpha(1f).setDuration(180).start();
            }
            pages[i].setVisibility(on ? View.VISIBLE : View.GONE);
        }
        NavBar.select(nav, index);
        if (index == 0) renderLive(LiveSession.CH_ALL);
        if (index == 1) loadMeetings();
    }

    private void hideKeyboard() {
        View focus = getCurrentFocus();
        if (focus == null) return;
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        imm.hideSoftInputFromWindow(focus.getWindowToken(), 0);
        focus.clearFocus();
    }

    // ---------------------------------------------------------------- Live

    private void setupLive() {
        Brand.gradientText((TextView) findViewById(R.id.live_title));
        status = findViewById(R.id.live_status);
        timer = findViewById(R.id.live_timer);
        wave = findViewById(R.id.live_wave);
        banner = findViewById(R.id.live_banner);
        bannerIcon = findViewById(R.id.live_banner_icon);
        bannerTitle = findViewById(R.id.live_banner_title);
        bannerBody = findViewById(R.id.live_banner_body);
        bannerAction = findViewById(R.id.live_banner_action);
        liveTabs = findViewById(R.id.live_tabs);
        tabInsights = findViewById(R.id.live_tab_insights);
        countInsights = findViewById(R.id.live_count_insights);
        transcriptPane = findViewById(R.id.live_transcript_pane);
        insightsPane = findViewById(R.id.live_insights_pane);
        transcriptScroll = findViewById(R.id.live_transcript_scroll);
        liveEmpty = findViewById(R.id.live_empty);
        emptyTitle = findViewById(R.id.live_empty_title);
        emptyBody = findViewById(R.id.live_empty_body);
        insightsEmpty = findViewById(R.id.live_insights_empty);
        insightsEmptyBody = findViewById(R.id.live_insights_empty_body);
        insightsBox = findViewById(R.id.live_insights);
        transcript = new TranscriptPane((LinearLayout) findViewById(R.id.live_transcript));
        pause = findViewById(R.id.live_pause);
        action = findViewById(R.id.live_action);
        actionIcon = findViewById(R.id.live_action_icon);
        actionText = findViewById(R.id.live_action_text);
        actionProgress = findViewById(R.id.live_action_progress);

        Press.apply(action);
        action.setOnClickListener(v -> onAction());
        pause.setOnClickListener(v -> RecordingService.send(this,
                LiveSession.state == LiveSession.PAUSED ? RecordingService.ACTION_RESUME : RecordingService.ACTION_PAUSE));
        if (liveTabs != null) {
            liveTabs.setOnCheckedChangeListener((group, id) -> showLivePane(id == R.id.live_tab_insights));
            showLivePane(liveTabs.getCheckedRadioButtonId() == R.id.live_tab_insights);
        }
        transcriptScroll.setOnScrollChangeListener((v, x, y, oldX, oldY) -> {
            View content = transcriptScroll.getChildAt(0);
            int range = content == null ? 0 : content.getHeight() + transcriptScroll.getPaddingTop() + transcriptScroll.getPaddingBottom();
            stick = y + transcriptScroll.getHeight() >= range - dp(48);
        });
    }

    /** Phone: one pane at a time, chosen with the tabs. Wide screens show both and have no tabs. */
    private void showLivePane(boolean insights) {
        transcriptPane.setVisibility(insights ? View.GONE : View.VISIBLE);
        insightsPane.setVisibility(insights ? View.VISIBLE : View.GONE);
    }

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!resumed) return;
            if (LiveSession.state != LiveSession.IDLE) {
                timer.setText(Fmt.clock(LiveSession.recordedMs));
                wave.push(LiveSession.level);
            }
            handler.postDelayed(this, 100);
        }
    };

    @Override
    public void onLiveChanged(int changes) {
        renderLive(changes);
        if (LiveSession.state == LiveSession.IDLE) consumeFinished();
    }

    private void renderLive(int changes) {
        Meeting m = LiveSession.meeting;
        if (m != shown) {
            shown = m;
            transcript.reset();
            insightsBox.removeAllViews();
            segCards.clear();
            segRevs.clear();
            stick = true;
            changes = LiveSession.CH_ALL;
        }
        if ((changes & LiveSession.CH_STATE) != 0) renderState();
        if ((changes & (LiveSession.CH_STATE | LiveSession.CH_TRANSCRIPT)) != 0) renderTranscript();
        if ((changes & (LiveSession.CH_STATE | LiveSession.CH_SEGMENTS)) != 0) renderSegments();
    }

    private void renderState() {
        int s = LiveSession.state;
        boolean idle = s == LiveSession.IDLE, finishing = s == LiveSession.FINISHING;

        int label, dot;
        if (s == LiveSession.STARTING) {
            label = R.string.status_connecting;
            dot = R.color.item_amber;
        } else if (s == LiveSession.RECORDING) {
            label = R.string.status_recording;
            dot = R.color.item_red;
        } else if (s == LiveSession.PAUSED) {
            label = R.string.status_paused;
            dot = R.color.item_amber;
        } else if (s == LiveSession.RECONNECTING) {
            label = R.string.status_reconnecting;
            dot = R.color.item_amber;
        } else if (finishing) {
            label = R.string.status_finishing;
            dot = R.color.primary;
        } else {
            label = R.string.status_ready;
            dot = R.color.on_surface_variant;
        }
        // A quick check was refused (often the rate limit of a free key): the next one waits a little.
        if (!idle && !finishing && Analyzer.fastWaiting()) {
            status.setText(getString(label) + " · " + getString(R.string.status_ai_wait));
            dot = R.color.item_amber;
        } else {
            status.setText(label);
        }
        status.setCompoundDrawableTintList(ColorStateList.valueOf(getColor(dot)));
        if (s == LiveSession.RECORDING) {
            if (pulse == null) pulse = Brand.pulse(status);
        } else {
            stopPulse();
        }

        action.setEnabled(!finishing);
        actionText.setText(idle ? R.string.action_start : finishing ? R.string.action_finishing : R.string.action_stop);
        actionIcon.setImageResource(idle ? R.drawable.ic_mic : R.drawable.ic_stop);
        actionIcon.setVisibility(finishing ? View.GONE : View.VISIBLE);
        actionProgress.setVisibility(finishing ? View.VISIBLE : View.GONE);
        action.setContentDescription(actionText.getText());

        boolean canPause = s == LiveSession.RECORDING || s == LiveSession.PAUSED || s == LiveSession.RECONNECTING;
        pause.setVisibility(canPause ? View.VISIBLE : View.GONE);
        pause.setImageResource(s == LiveSession.PAUSED ? R.drawable.ic_play : R.drawable.ic_pause);
        pause.setContentDescription(getString(s == LiveSession.PAUSED ? R.string.cd_resume : R.string.cd_pause));

        wave.setActive(s == LiveSession.RECORDING || s == LiveSession.RECONNECTING || s == LiveSession.STARTING);
        if (idle) timer.setText(R.string.timer_zero);
        else timer.setText(Fmt.clock(LiveSession.recordedMs));

        if (!idle && Prefs.keepScreenOn(this)) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        renderBanner(idle);
    }

    private void stopPulse() {
        if (pulse == null) return;
        pulse.cancel();
        pulse = null;
        status.setScaleX(1f);
        status.setScaleY(1f);
    }

    /** When idle: a missing API key, or why the last recording stopped. */
    private void renderBanner(boolean idle) {
        boolean noKey = idle && Prefs.apiKey(this).isEmpty();
        boolean error = idle && !noKey && LiveSession.error != null;
        banner.setVisibility(noKey || error ? View.VISIBLE : View.GONE);
        if (noKey) {
            bannerIcon.setImageResource(R.drawable.ic_key);
            bannerIcon.setBackgroundTintList(ColorStateList.valueOf(getColor(R.color.primary_container)));
            bannerIcon.setImageTintList(ColorStateList.valueOf(getColor(R.color.on_primary_container)));
            bannerTitle.setText(R.string.banner_key_title);
            bannerBody.setText(R.string.banner_key_body);
            bannerAction.setText(R.string.banner_key_action);
            bannerAction.setOnClickListener(v -> openSettingsForKey());
        } else if (error) {
            bannerIcon.setImageResource(R.drawable.ic_warning);
            bannerIcon.setBackgroundTintList(ColorStateList.valueOf(getColor(R.color.error_container)));
            bannerIcon.setImageTintList(ColorStateList.valueOf(getColor(R.color.on_error_container)));
            bannerTitle.setText(R.string.banner_error_title);
            bannerBody.setText(LiveSession.error);
            if (LiveSession.errorIsKey) {
                bannerAction.setText(R.string.banner_key_action);
                bannerAction.setOnClickListener(v -> openSettingsForKey());
            } else {
                bannerAction.setText(R.string.retry);
                bannerAction.setOnClickListener(v -> onAction());
            }
        }
    }

    private void renderTranscript() {
        Meeting m = shown;
        String interim = LiveSession.interim;
        boolean has = m != null && (!m.utterances.isEmpty() || !interim.trim().isEmpty());
        boolean active = LiveSession.state != LiveSession.IDLE;
        liveEmpty.setVisibility(has ? View.GONE : View.VISIBLE);
        transcriptScroll.setVisibility(has ? View.VISIBLE : View.INVISIBLE);
        emptyTitle.setText(active ? R.string.listening_title : R.string.empty_live_title);
        emptyBody.setText(active ? R.string.listening_body : R.string.empty_live_body);
        if (m != null && transcript.sync(m, interim) && stick) {
            transcriptScroll.post(() -> transcriptScroll.scrollTo(0, 1 << 28));
        }
    }

    private void renderSegments() {
        Meeting m = shown;
        int count = m == null ? 0 : m.segments.size();
        LayoutInflater inflater = getLayoutInflater();
        while (segCards.size() < count) {
            View card = SegmentCards.create(inflater, insightsBox);
            insightsBox.addView(card, 0); // the newest part on top
            card.setAlpha(0f);
            card.setTranslationY(dp(12));
            card.animate().alpha(1f).translationY(0f).setDuration(220).start();
            segCards.add(card);
            segRevs.add(-1);
        }
        int visible = 0;
        for (int i = 0; i < count; i++) {
            Meeting.Seg s = m.segments.get(i);
            if (segRevs.get(i) != s.rev) {
                SegmentCards.bind(segCards.get(i), s, this);
                segRevs.set(i, s.rev);
            }
            if (SegmentCards.shows(s)) visible++;
        }
        insightsEmpty.setVisibility(visible == 0 ? View.VISIBLE : View.GONE);
        insightsEmptyBody.setText(Prefs.insights(this) ? R.string.empty_insights_body : R.string.insights_off_body);
        int total = m == null ? 0 : m.insightTotal() + m.checkTotal();
        if (tabInsights != null) tabInsights.setText(total > 0 ? getString(R.string.tab_insights) + "  " + total : getString(R.string.tab_insights));
        if (countInsights != null) {
            countInsights.setText(String.valueOf(total));
            countInsights.setVisibility(total > 0 ? View.VISIBLE : View.GONE);
        }
    }

    @Override
    public void onRetry(Meeting.Seg seg) {
        Meeting m = LiveSession.meeting;
        if (m != null && m.segments.contains(seg)) Analyzer.analyze(this, m, seg);
    }

    private void onAction() {
        int s = LiveSession.state;
        if (s == LiveSession.FINISHING) return;
        if (s != LiveSession.IDLE) {
            Dialogs.confirm(this, R.drawable.ic_stop, getString(R.string.stop_title), getString(R.string.stop_message),
                    getString(R.string.action_stop), false, () -> RecordingService.send(this, RecordingService.ACTION_STOP));
            return;
        }
        flushKey();
        if (Prefs.apiKey(this).isEmpty()) {
            openSettingsForKey();
            return;
        }
        ArrayList<String> ask = new ArrayList<>();
        boolean mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        if (!mic) ask.add(Manifest.permission.RECORD_AUDIO);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                && (!mic || !Prefs.raw(this, "asked_notifications").equals("yes"))) {
            ask.add(Manifest.permission.POST_NOTIFICATIONS);
            Prefs.put(this, "asked_notifications", "yes");
        }
        if (!ask.isEmpty()) {
            requestPermissions(ask.toArray(new String[0]), REQUEST_PERMISSIONS);
            return;
        }
        startRecording();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode != REQUEST_PERMISSIONS) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startRecording();
        } else {
            Snack.show(this, getString(R.string.mic_denied), getString(R.string.open_app_settings), () -> {
                try {
                    startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null)));
                } catch (RuntimeException ignored) {
                }
            });
        }
    }

    private void startRecording() {
        if (LiveSession.state != LiveSession.IDLE) return;
        LiveSession.error = null;
        if (liveTabs != null) liveTabs.check(R.id.live_tab_transcript);
        RecordingService.send(this, RecordingService.ACTION_START);
    }

    /** The meeting that just ended opens once; a short notice is shown when there is nothing to open. */
    private void consumeFinished() {
        if (!resumed) return;
        String id = LiveSession.finishedId;
        int notice = LiveSession.notice;
        LiveSession.finishedId = null;
        LiveSession.notice = 0;
        if (id != null) openMeeting(id);
        else if (notice != 0) Snack.show(this, getString(notice));
    }

    private void openMeeting(String id) {
        startActivity(new Intent(this, MeetingActivity.class).putExtra(MeetingActivity.EXTRA_ID, id));
    }

    private void openSettingsForKey() {
        showTab(2);
        ((ScrollView) pages[2]).scrollTo(0, 0);
        keyField.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        imm.showSoftInput(keyField, InputMethodManager.SHOW_IMPLICIT);
    }

    // ---------------------------------------------------------------- Meetings

    private void setupMeetings() {
        meetingsList = findViewById(R.id.meetings_list);
        meetingsEmpty = findViewById(R.id.meetings_empty);
        meetingsLoading = findViewById(R.id.meetings_loading);
        findViewById(R.id.meetings_empty_action).setOnClickListener(v -> showTab(0));
    }

    private void loadMeetings() {
        Meeting live = LiveSession.meeting;
        Store.list(this, live == null ? null : live.id, metas -> {
            if (!isDestroyed()) renderMeetings(metas);
        });
    }

    private void renderMeetings(ArrayList<Store.Meta> metas) {
        meetingsLoading.setVisibility(View.GONE);
        meetingsList.removeAllViews();
        meetingsEmpty.setVisibility(metas.isEmpty() ? View.VISIBLE : View.GONE);
        meetingsList.setVisibility(metas.isEmpty() ? View.GONE : View.VISIBLE);
        int columns = Math.max(1, getResources().getInteger(R.integer.meeting_columns));
        LayoutInflater inflater = getLayoutInflater();
        LinearLayout row = null;
        for (int i = 0; i < metas.size(); i++) {
            final Store.Meta x = metas.get(i);
            if (columns > 1 && i % columns == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setBaselineAligned(false);
                meetingsList.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            ViewGroup parent = columns > 1 ? row : meetingsList;
            View v = inflater.inflate(R.layout.item_meeting, parent, false);
            String when = Fmt.dateTime(this, x.startedAt);
            ((TextView) v.findViewById(R.id.row_title)).setText(x.title.isEmpty() ? getString(R.string.meeting_untitled, when) : x.title);
            StringBuilder meta = new StringBuilder(when).append(" · ").append(Fmt.clock(x.durationMs));
            if (x.insights > 0) meta.append(" · ").append(getString(R.string.meta_insights, x.insights));
            ((TextView) v.findViewById(R.id.row_meta)).setText(meta);
            v.setOnClickListener(o -> openMeeting(x.id));
            v.setOnLongClickListener(o -> {
                confirmDelete(x.id);
                return true;
            });
            if (columns > 1) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                lp.setMarginStart(i % columns == 0 ? 0 : dp(10));
                lp.bottomMargin = dp(10);
                row.addView(v, lp);
            } else {
                meetingsList.addView(v);
            }
        }
        if (columns > 1 && row != null) {
            for (int k = metas.size() % columns; k != 0 && k < columns; k++) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, 1, 1f);
                lp.setMarginStart(dp(10));
                row.addView(new View(this), lp);
            }
        } else if (columns == 1) {
            ListGroups.apply(meetingsList);
        }
    }

    private void confirmDelete(final String id) {
        Dialogs.confirm(this, R.drawable.ic_delete, getString(R.string.delete_title), getString(R.string.delete_message),
                getString(R.string.delete), true, () -> {
                    Store.delete(this, id);
                    loadMeetings();
                    Snack.show(this, getString(R.string.deleted));
                });
    }

    // ---------------------------------------------------------------- Settings

    private void setupSettings() {
        keyField = findViewById(R.id.set_key);
        liveModelField = findViewById(R.id.set_live_model);
        analysisModelField = findViewById(R.id.set_analysis_model);
        vocabField = findViewById(R.id.set_vocab);
        testResult = findViewById(R.id.set_test_result);
        testButton = findViewById(R.id.set_test);

        keyField.setText(Prefs.apiKey(this));
        liveModelField.setText(Prefs.liveModel(this));
        analysisModelField.setText(Prefs.analysisModel(this));
        vocabField.setText(Prefs.vocabulary(this));
        keyField.addTextChangedListener(watch(() -> {
            testResult.setVisibility(View.GONE);
            handler.removeCallbacks(saveKey);
            handler.postDelayed(saveKey, 500);
        }));
        liveModelField.addTextChangedListener(watch(() -> Prefs.put(this, "live_model", liveModelField.getText().toString().trim())));
        analysisModelField.addTextChangedListener(watch(() -> Prefs.put(this, "analysis_model", analysisModelField.getText().toString().trim())));
        vocabField.addTextChangedListener(watch(() -> Prefs.put(this, "vocabulary", vocabField.getText().toString())));

        findViewById(R.id.set_key_show).setOnClickListener(v -> {
            keyShown = !keyShown;
            keyField.setTransformationMethod(keyShown ? null : PasswordTransformationMethod.getInstance());
            keyField.setSelection(keyField.length());
        });
        findViewById(R.id.set_get_key).setOnClickListener(v -> SegmentCards.openLink(this, "https://aistudio.google.com/apikey"));
        testButton.setOnClickListener(v -> testConnection());

        languageChips = new CheckBox[] {findViewById(R.id.set_lang_auto), findViewById(R.id.set_lang_he),
                findViewById(R.id.set_lang_en), findViewById(R.id.set_lang_both)};
        selectLanguage(Prefs.language(this));
        for (int i = 0; i < languageChips.length; i++) {
            final String value = LANGUAGES[i];
            languageChips[i].setOnClickListener(v -> {
                Prefs.put(this, "language", value);
                selectLanguage(value);
            });
        }

        RadioGroup mode = findViewById(R.id.set_mode);
        mode.check(Prefs.smartMode(this) ? R.id.set_mode_smart : R.id.set_mode_verbatim);
        mode.setOnCheckedChangeListener((g, id) -> Prefs.put(this, "smart_mode", id == R.id.set_mode_smart));

        // Two rows, one choice: the full analysis (30 s and up) and the quick fact check (5 to 15 s).
        final RadioGroup segment = findViewById(R.id.set_segment);
        final RadioGroup segmentFast = findViewById(R.id.set_segment_fast);
        final View segmentWarning = findViewById(R.id.set_seg_warning);
        int seconds = Prefs.segmentSeconds(this);
        if (Segmenter.isFast(seconds)) {
            segmentFast.check(seconds <= 5 ? R.id.set_seg_5 : seconds <= 10 ? R.id.set_seg_10 : R.id.set_seg_15);
        } else {
            segment.check(seconds <= 30 ? R.id.set_seg_30 : seconds >= 120 ? R.id.set_seg_120 : R.id.set_seg_60);
        }
        segmentWarning.setVisibility(Segmenter.isFast(seconds) ? View.VISIBLE : View.GONE);
        // clearCheck() reports the button it unchecks as checked once more, so the other row is cleared under a guard
        final boolean[] clearing = {false};
        segment.setOnCheckedChangeListener((g, id) -> {
            if (id == View.NO_ID || clearing[0]) return;
            Prefs.put(this, "segment_seconds", id == R.id.set_seg_30 ? 30 : id == R.id.set_seg_120 ? 120 : 60);
            clearing[0] = true;
            segmentFast.clearCheck();
            clearing[0] = false;
            segmentWarning.setVisibility(View.GONE);
        });
        segmentFast.setOnCheckedChangeListener((g, id) -> {
            if (id == View.NO_ID || clearing[0]) return;
            Prefs.put(this, "segment_seconds", id == R.id.set_seg_5 ? 5 : id == R.id.set_seg_10 ? 10 : 15);
            clearing[0] = true;
            segment.clearCheck();
            clearing[0] = false;
            segmentWarning.setVisibility(View.VISIBLE);
        });

        RadioGroup out = findViewById(R.id.set_out_lang);
        String language = Prefs.outputLanguage(this);
        out.check("he".equals(language) ? R.id.set_out_he : "en".equals(language) ? R.id.set_out_en : R.id.set_out_auto);
        out.setOnCheckedChangeListener((g, id) ->
                Prefs.put(this, "output_language", id == R.id.set_out_he ? "he" : id == R.id.set_out_en ? "en" : "auto"));

        insightsSwitch = bindSwitch(R.id.set_insights, "insights", Prefs.insights(this));
        factSwitch = bindSwitch(R.id.set_factcheck, "fact_check", Prefs.factCheck(this));
        searchSwitch = bindSwitch(R.id.set_search, "search", Prefs.search(this));
        bindSwitch(R.id.set_summary, "auto_summary", Prefs.autoSummary(this));
        bindSwitch(R.id.set_save_audio, "save_audio", Prefs.saveAudio(this));
        bindSwitch(R.id.set_keep_on, "keep_screen_on", Prefs.keepScreenOn(this));
        updateDependents();

        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            ((TextView) findViewById(R.id.set_version)).setText(getString(R.string.about_version, info.versionName, info.versionCode));
        } catch (Exception ignored) {
        }

        // Keep the field being typed in above the keyboard, and the floating bar out of its way.
        final ScrollView scroll = (ScrollView) pages[2];
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            int extra = 0;
            if (Build.VERSION.SDK_INT >= 30) {
                int ime = insets.getInsets(WindowInsets.Type.ime()).bottom;
                int bars = insets.getInsets(WindowInsets.Type.systemBars()).bottom;
                extra = Math.max(0, ime - bars);
            }
            v.setPadding(0, 0, 0, extra);
            nav.setVisibility(extra > 0 ? View.GONE : View.VISIBLE);
            if (extra > 0) {
                v.post(() -> {
                    View focus = getCurrentFocus();
                    if (focus != null) focus.requestRectangleOnScreen(new Rect(0, 0, focus.getWidth(), focus.getHeight() + dp(24)), false);
                });
            }
            return insets;
        });
    }

    private void selectLanguage(String value) {
        boolean any = false;
        for (int i = 0; i < languageChips.length; i++) {
            boolean on = LANGUAGES[i].equals(value);
            languageChips[i].setChecked(on);
            any |= on;
        }
        if (!any) languageChips[0].setChecked(true);
    }

    private Switch bindSwitch(int id, final String key, boolean value) {
        Switch s = findViewById(id);
        s.setChecked(value);
        s.setOnCheckedChangeListener((button, checked) -> {
            Prefs.put(this, key, checked);
            updateDependents();
        });
        return s;
    }

    /** Fact checks need the analysis, and the search needs the fact checks. */
    private void updateDependents() {
        if (searchSwitch == null) return;
        factSwitch.setEnabled(insightsSwitch.isChecked());
        searchSwitch.setEnabled(insightsSwitch.isChecked() && factSwitch.isChecked());
    }

    private final Runnable saveKey = () -> Prefs.setApiKey(this, keyField.getText().toString());

    /** Saves a key that was just typed, without waiting. */
    private void flushKey() {
        if (keyField == null) return;
        handler.removeCallbacks(saveKey);
        if (!keyField.getText().toString().trim().equals(Prefs.apiKey(this))) saveKey.run();
    }

    private void testConnection() {
        flushKey();
        hideKeyboard();
        final String key = Prefs.apiKey(this);
        if (key.isEmpty()) {
            showTest(getString(R.string.test_no_key), R.color.error);
            return;
        }
        final String analysis = Prefs.analysisModel(this), live = Prefs.liveModel(this);
        testButton.setEnabled(false);
        showTest(getString(R.string.test_running), R.color.on_surface_variant);
        background.execute(() -> {
            final String analysisError = Gemini.probe(key, analysis);
            final String liveError = analysisError == null ? Gemini.probe(key, live) : null;
            handler.post(() -> {
                if (isDestroyed()) return;
                testButton.setEnabled(true);
                if (analysisError == null && liveError == null) {
                    showTest(getString(R.string.test_ok), R.color.item_green);
                } else {
                    String model = analysisError != null ? analysis : live;
                    String reason = analysisError != null ? analysisError : liveError;
                    showTest(getString(R.string.test_model_fmt, model, Fmt.clip(reason, 220)), R.color.error);
                }
            });
        });
    }

    private void showTest(String text, int color) {
        testResult.setText(text);
        testResult.setTextColor(getColor(color));
        testResult.setVisibility(View.VISIBLE);
    }

    private static TextWatcher watch(final Runnable changed) {
        return new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                changed.run();
            }
        };
    }
}
