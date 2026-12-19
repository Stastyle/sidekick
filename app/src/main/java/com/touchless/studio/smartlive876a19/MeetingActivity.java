package com.touchless.studio.smartlive876a19;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import com.touchless.studio.smartlive876a19.kit.Dialogs;
import com.touchless.studio.smartlive876a19.kit.EdgeToEdge;
import com.touchless.studio.smartlive876a19.kit.Snack;

import java.io.File;
import java.util.ArrayList;

/** One saved meeting: its summary, the insights and fact checks of each part, the transcript, and the audio. */
public class MeetingActivity extends Activity implements Analyzer.Listener, SegmentCards.Host {
    static final String EXTRA_ID = "id";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Meeting meeting;
    private MediaPlayer player;
    private boolean prepared, seeking, showRaw;
    private String transcriptShown = "";

    private TextView title, heroMeta, heroTitle, statTime, statInsights, statChecks, position, duration, summaryStateText, insightsNone, transcriptNone;
    private View playerCard, summaryState, summaryStateIcon, summaryProgress, paneSummary, paneInsights, paneTranscript;
    private Button summaryGenerate;
    private ImageButton play;
    private SeekBar seek;
    private LinearLayout summaryBody, insightsList, transcriptList;
    private CheckBox chipCorrected, chipRaw;
    private RadioGroup tabs;
    private final ArrayList<View> cards = new ArrayList<>();
    private final ArrayList<Integer> revs = new ArrayList<>();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_meeting);
        EdgeToEdge.apply(findViewById(R.id.root));
        meeting = Store.get(this, getIntent().getStringExtra(EXTRA_ID));
        if (meeting == null) {
            Toast.makeText(this, R.string.meeting_missing, Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        showRaw = state != null && state.getBoolean("raw");

        title = findViewById(R.id.meeting_title);
        heroMeta = findViewById(R.id.meeting_hero_meta);
        heroTitle = findViewById(R.id.meeting_hero_title);
        statTime = findViewById(R.id.meeting_stat_time);
        statInsights = findViewById(R.id.meeting_stat_insights);
        statChecks = findViewById(R.id.meeting_stat_checks);
        playerCard = findViewById(R.id.meeting_player);
        play = findViewById(R.id.meeting_play);
        seek = findViewById(R.id.meeting_seek);
        position = findViewById(R.id.meeting_pos);
        duration = findViewById(R.id.meeting_dur);
        tabs = findViewById(R.id.meeting_tabs);
        paneSummary = findViewById(R.id.pane_summary);
        paneInsights = findViewById(R.id.pane_insights);
        paneTranscript = findViewById(R.id.pane_transcript);
        summaryState = findViewById(R.id.summary_state);
        summaryStateIcon = findViewById(R.id.summary_state_icon);
        summaryProgress = findViewById(R.id.summary_progress);
        summaryStateText = findViewById(R.id.summary_state_text);
        summaryGenerate = findViewById(R.id.summary_generate);
        summaryBody = findViewById(R.id.summary_body);
        insightsList = findViewById(R.id.insights_list);
        insightsNone = findViewById(R.id.insights_none);
        transcriptList = findViewById(R.id.transcript_list);
        transcriptNone = findViewById(R.id.transcript_none);
        chipCorrected = findViewById(R.id.chip_corrected);
        chipRaw = findViewById(R.id.chip_raw);

        // On a wide screen the content keeps a comfortable reading width.
        if (getResources().getConfiguration().screenWidthDp > 760) {
            View content = findViewById(R.id.meeting_content);
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) content.getLayoutParams();
            lp.width = dp(720);
            lp.gravity = Gravity.CENTER_HORIZONTAL;
            content.setLayoutParams(lp);
        }

        findViewById(R.id.meeting_back).setOnClickListener(v -> finish());
        findViewById(R.id.meeting_share).setOnClickListener(v -> share());
        findViewById(R.id.meeting_delete).setOnClickListener(v -> confirmDelete());
        findViewById(R.id.transcript_copy).setOnClickListener(v -> copyTranscript());
        tabs.setOnCheckedChangeListener((group, id) -> showPane(id));
        chipCorrected.setOnClickListener(v -> setRaw(false));
        chipRaw.setOnClickListener(v -> setRaw(true));
        summaryGenerate.setOnClickListener(v -> {
            if (Prefs.apiKey(this).isEmpty()) Snack.show(this, getString(R.string.banner_key_title));
            else if (meeting.summaryState != Meeting.RUNNING) Analyzer.summarize(this, meeting);
        });
        play.setOnClickListener(v -> togglePlay());
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser) position.setText(Fmt.clock(progress));
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
                seeking = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                seeking = false;
                if (prepared) player.seekTo(bar.getProgress());
            }
        });

        setupPlayer();
        showPane(tabs.getCheckedRadioButtonId());
        render();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("raw", showRaw);
    }

    @Override
    protected void onStart() {
        super.onStart();
        Analyzer.add(this);
        if (meeting != null) render();
    }

    @Override
    protected void onStop() {
        Analyzer.remove(this);
        super.onStop();
    }

    @Override
    protected void onPause() {
        if (prepared && player.isPlaying()) togglePlay();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        releasePlayer();
        super.onDestroy();
    }

    @Override
    public void onMeetingChanged(Meeting m) {
        if (m == meeting && !isDestroyed()) render();
    }

    @Override
    public void onRetry(Meeting.Seg seg) {
        if (Prefs.apiKey(this).isEmpty()) Snack.show(this, getString(R.string.banner_key_title));
        else if (seg.state != Meeting.RUNNING) Analyzer.analyze(this, meeting, seg);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void showPane(int tabId) {
        paneSummary.setVisibility(tabId == R.id.meeting_tab_summary ? View.VISIBLE : View.GONE);
        paneInsights.setVisibility(tabId == R.id.meeting_tab_insights ? View.VISIBLE : View.GONE);
        paneTranscript.setVisibility(tabId == R.id.meeting_tab_transcript ? View.VISIBLE : View.GONE);
    }

    private void setRaw(boolean raw) {
        showRaw = raw;
        renderTranscript();
    }

    // ---- drawing ----

    private void render() {
        String name = Export.title(this, meeting);
        title.setText(name);
        heroTitle.setText(name);
        heroMeta.setText(Fmt.dateTime(this, meeting.startedAt));
        statTime.setText(Fmt.clock(meeting.durationMs));
        int insights = meeting.insightTotal(), checks = meeting.checkTotal();
        statInsights.setText(getString(R.string.meta_insights, insights));
        statInsights.setVisibility(insights > 0 ? View.VISIBLE : View.GONE);
        statChecks.setText(getString(R.string.meta_checks, checks));
        statChecks.setVisibility(checks > 0 ? View.VISIBLE : View.GONE);
        renderSummary();
        renderInsights();
        renderTranscript();
    }

    private void renderSummary() {
        Meeting.Summary s = meeting.summary;
        boolean running = meeting.summaryState == Meeting.RUNNING;
        boolean show = s != null && !running;
        summaryBody.setVisibility(show ? View.VISIBLE : View.GONE);
        summaryState.setVisibility(show ? View.GONE : View.VISIBLE);
        if (!show) {
            boolean failed = meeting.summaryState == Meeting.FAILED;
            boolean empty = meeting.utterances.isEmpty();
            summaryProgress.setVisibility(running ? View.VISIBLE : View.GONE);
            summaryStateIcon.setVisibility(running ? View.GONE : View.VISIBLE);
            summaryGenerate.setVisibility(running || empty ? View.GONE : View.VISIBLE);
            summaryGenerate.setText(failed ? R.string.retry : R.string.summary_generate);
            if (running) summaryStateText.setText(R.string.summary_generating);
            else if (empty) summaryStateText.setText(R.string.no_transcript);
            else if (failed) summaryStateText.setText(getString(R.string.summary_failed)
                    + (meeting.summaryError.isEmpty() ? "" : "\n" + Fmt.clip(meeting.summaryError, 200)));
            else summaryStateText.setText(R.string.summary_empty_body);
            return;
        }
        summaryBody.removeAllViews();
        LayoutInflater inflater = getLayoutInflater();
        if (!s.text.isEmpty()) {
            TextView text = new TextView(this, null, 0, R.style.ParaText);
            text.setText(s.text);
            text.setTextIsSelectable(true);
            summaryBody.addView(text);
        }
        SegmentCards.group(inflater, summaryBody, R.drawable.ic_bulb, R.color.item_violet, R.string.label_key_points, s.keyPoints);
        SegmentCards.group(inflater, summaryBody, R.drawable.ic_flag, R.color.item_blue, R.string.label_decisions, s.decisions);
        SegmentCards.group(inflater, summaryBody, R.drawable.ic_check_circle, R.color.item_green, R.string.label_actions,
                SegmentCards.actionLines(this, s.actions));
        SegmentCards.group(inflater, summaryBody, R.drawable.ic_help, R.color.item_amber, R.string.label_questions, s.questions);
    }

    private void renderInsights() {
        LayoutInflater inflater = getLayoutInflater();
        int count = meeting.segments.size();
        while (cards.size() < count) {
            View card = SegmentCards.create(inflater, insightsList);
            insightsList.addView(card);
            cards.add(card);
            revs.add(-1);
        }
        int visible = 0;
        for (int i = 0; i < count; i++) {
            Meeting.Seg s = meeting.segments.get(i);
            if (revs.get(i) != s.rev) {
                SegmentCards.bind(cards.get(i), s, this);
                revs.set(i, s.rev);
            }
            if (s.state != Meeting.NEW) visible++;
        }
        insightsNone.setVisibility(visible == 0 ? View.VISIBLE : View.GONE);
    }

    /** The transcript by part, each with its time; a tap on a part plays the audio from there. */
    private void renderTranscript() {
        boolean anyCorrected = false;
        for (Meeting.Seg s : meeting.segments) if (!s.corrected.isEmpty()) anyCorrected = true;
        chipCorrected.setVisibility(anyCorrected ? View.VISIBLE : View.GONE);
        chipRaw.setVisibility(anyCorrected ? View.VISIBLE : View.GONE);
        chipCorrected.setChecked(!showRaw);
        chipRaw.setChecked(showRaw);

        String text = Export.transcript(meeting, showRaw);
        String shownKey = (prepared ? "p" : "n") + text;
        if (shownKey.equals(transcriptShown)) return;
        transcriptShown = shownKey;
        transcriptList.removeAllViews();
        long covered = -1;
        for (Meeting.Seg s : meeting.segments) {
            addBlock(s.startMs, showRaw ? s.raw : s.bestText());
            covered = Math.max(covered, s.endMs);
        }
        StringBuilder rest = new StringBuilder();
        long restStart = -1;
        for (Meeting.Utt u : meeting.utterances) {
            if (u.end <= covered) continue;
            if (restStart < 0) restStart = u.start;
            rest.append(u.text).append(' ');
        }
        if (rest.length() > 0) addBlock(restStart, rest.toString().trim());
        boolean empty = transcriptList.getChildCount() == 0;
        transcriptList.setVisibility(empty ? View.GONE : View.VISIBLE);
        transcriptNone.setVisibility(empty ? View.VISIBLE : View.GONE);
        findViewById(R.id.transcript_bar).setVisibility(empty ? View.GONE : View.VISIBLE);
    }

    private void addBlock(final long startMs, String text) {
        View block = getLayoutInflater().inflate(R.layout.item_paragraph, transcriptList, false);
        ((TextView) block.findViewById(R.id.para_time)).setText(Fmt.clock(startMs));
        ((TextView) block.findViewById(R.id.para_text)).setText(text);
        if (prepared) {
            TypedValue ripple = new TypedValue();
            getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
            block.setBackgroundResource(ripple.resourceId);
            block.setOnClickListener(v -> playFrom(startMs));
        }
        transcriptList.addView(block);
    }

    // ---- audio ----

    private void setupPlayer() {
        File file = Store.audioFile(this, meeting.id);
        if (!meeting.hasAudio || !file.exists() || file.length() < 1000) return;
        try {
            player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
            player.setDataSource(file.getAbsolutePath());
            player.setOnPreparedListener(mp -> {
                prepared = true;
                seek.setMax(mp.getDuration());
                duration.setText(Fmt.clock(mp.getDuration()));
                playerCard.setVisibility(View.VISIBLE);
                renderTranscript();
            });
            player.setOnCompletionListener(mp -> {
                play.setImageResource(R.drawable.ic_play);
                handler.removeCallbacks(progress);
                seek.setProgress(seek.getMax());
            });
            player.setOnErrorListener((mp, what, extra) -> {
                prepared = false;
                playerCard.setVisibility(View.GONE);
                return true;
            });
            player.prepareAsync();
        } catch (Exception e) {
            releasePlayer();
        }
    }

    private void releasePlayer() {
        prepared = false;
        if (player != null) {
            try {
                player.release();
            } catch (RuntimeException ignored) {
            }
            player = null;
        }
    }

    private final Runnable progress = new Runnable() {
        @Override
        public void run() {
            if (!prepared) return;
            if (!seeking) {
                int at = player.getCurrentPosition();
                seek.setProgress(at);
                position.setText(Fmt.clock(at));
            }
            if (player.isPlaying()) handler.postDelayed(this, 250);
        }
    };

    private void togglePlay() {
        if (!prepared) return;
        if (player.isPlaying()) {
            player.pause();
            play.setImageResource(R.drawable.ic_play);
        } else {
            if (seek.getProgress() >= seek.getMax()) player.seekTo(0);
            player.start();
            play.setImageResource(R.drawable.ic_pause);
            handler.removeCallbacks(progress);
            handler.post(progress);
        }
    }

    private void playFrom(long ms) {
        if (!prepared) return;
        int to = (int) Math.max(0, Math.min(ms, player.getDuration() - 500));
        player.seekTo(to);
        seek.setProgress(to);
        position.setText(Fmt.clock(to));
        if (!player.isPlaying()) togglePlay();
    }

    // ---- actions ----

    private void share() {
        Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, Export.title(this, meeting))
                .putExtra(Intent.EXTRA_TEXT, Export.text(this, meeting));
        try {
            startActivity(Intent.createChooser(send, getString(R.string.share_title)));
        } catch (RuntimeException ignored) {
        }
    }

    private void copyTranscript() {
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        clipboard.setPrimaryClip(ClipData.newPlainText(Export.title(this, meeting), Export.transcript(meeting, showRaw)));
        Snack.show(this, getString(R.string.copied));
    }

    private void confirmDelete() {
        Dialogs.confirm(this, R.drawable.ic_delete, getString(R.string.delete_title), getString(R.string.delete_message),
                getString(R.string.delete), true, () -> {
                    releasePlayer();
                    Store.delete(this, meeting.id);
                    Toast.makeText(this, R.string.deleted, Toast.LENGTH_SHORT).show();
                    finish();
                });
    }
}
