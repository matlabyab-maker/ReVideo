package com.revideo.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final int PICK_VIDEOS = 41;
    private static final int COLUMNS = 5;
    private final ArrayList<Uri> videos = new ArrayList<>();
    private final ArrayList<String> videoNames = new ArrayList<>();
    private MediaPlayer player;
    private TextureView videoView;
    private Surface videoSurface;
    private boolean surfaceReady = false;
    private int currentVideo = 0;
    private float playbackSpeed = 1.0f;
    private TextView status;
    private TextView gestureHint;
    private GridLayout storyboard;
    private ScrollView storyboardScroll;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable hideHint = () -> {
        if (gestureHint != null) gestureHint.setVisibility(View.GONE);
    };
    private float downX, downY;
    private float startingBrightness;
    private int startingVolume;
    private boolean gestureActive = false;
    private int gestureMode = 0; // 1 brightness, 2 volume

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        buildScreen();
    }

    private android.graphics.drawable.GradientDrawable box(int color, int stroke) {
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
        d.setColor(color);
        d.setStroke(dp(1), stroke);
        d.setCornerRadius(dp(1));
        return d;
    }

    private LinearLayout horizontal() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        return row;
    }

    private Button button(String label, Runnable action, boolean side) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(side ? 12 : 10);
        b.setIncludeFontPadding(true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(1), 0, dp(1), 0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setTextColor(Color.rgb(166, 100, 35));
        b.setBackground(box(Color.rgb(246, 245, 240), Color.BLACK));
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private void topButton(LinearLayout row, String label, Runnable action) {
        Button b = button(label, action, false);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(59), 1f);
        p.setMargins(dp(1), dp(1), dp(1), dp(1));
        row.addView(b, p);
    }

    private void controlButton(LinearLayout row, String label, Runnable action) {
        Button b = button(label, action, false);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(47), 1f);
        p.setMargins(dp(1), dp(1), dp(1), dp(1));
        row.addView(b, p);
    }

    private void sideButton(LinearLayout column, String label, Runnable action, float weight) {
        Button b = button(label, action, true);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, weight);
        p.setMargins(dp(1), dp(1), dp(1), dp(1));
        column.addView(b, p);
    }

    private void buildScreen() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);
        setContentView(root);

        LinearLayout top = horizontal();
        topButton(top, "Import\n.Videos", this::pickVideos);
        topButton(top, "Export\n.Videos", () -> toast("Export will be added in a later stage."));
        Button delete = button("Delete", this::removeCurrentVideo, false);
        delete.setTextColor(Color.WHITE);
        delete.setBackground(box(Color.rgb(225, 65, 65), Color.BLACK));
        top.addView(delete, new LinearLayout.LayoutParams(0, dp(59), 1f));
        topButton(top, "On Video\n.Text\n.Videos", () -> toast("On-video text: later stage"));
        topButton(top, "Make By\n.Noise\n.Blur\n.Sharpen", () -> toast("Effects: later stage"));
        topButton(top, "Edit\n.Color\n.Light", () -> toast("Color and light: use swipe on player for brightness"));
        topButton(top, "ReDo\nUnDo", () -> toast("Undo / redo: later stage"));
        topButton(top, "Traks\n.Videos\nVoices\nSubtitles", () -> showTracks());
        topButton(top, ".Crop\n.Resize\n.Ratio", () -> toast("Crop / resize: later stage"));
        topButton(top, ".Merge\n.Join", () -> toast("Merge / join: later stage"));
        root.addView(top);

        LinearLayout center = new LinearLayout(this);
        center.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(center, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.12f));

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        center.addView(left, new LinearLayout.LayoutParams(dp(68),
                ViewGroup.LayoutParams.MATCH_PARENT));
        sideButton(left, "REST", this::restart, 1f);
        sideButton(left, "Forward\nPlay", () -> seekBy(5000), 1f);
        sideButton(left, "Repeat\nA to B", () -> toast("A–B repeat: later stage"), 1f);
        sideButton(left, "Back\nPlay", () -> seekBy(-5000), 1f);
        sideButton(left, "Next\nVideo", this::nextVideo, 1f);
        sideButton(left, "Next\nSlide", () -> toast("Storyboard navigation: later stage"), 1f);
        sideButton(left, "Cover\nFrame", () -> toast("Cover frame: later stage"), 1f);
        sideButton(left, "Video\nInfo", this::showVideoInfo, 1f);

        FrameLayout playerFrame = new FrameLayout(this);
        playerFrame.setBackgroundColor(Color.BLACK);
        center.addView(playerFrame, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        videoView = new TextureView(this);
        videoView.setBackgroundColor(Color.BLACK);
        videoView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(android.graphics.SurfaceTexture st, int w, int h) {
                surfaceReady = true;
                if (videoSurface != null) videoSurface.release();
                videoSurface = new Surface(st);
                if (!videos.isEmpty()) playCurrent();
            }
            @Override public void onSurfaceTextureSizeChanged(android.graphics.SurfaceTexture st, int w, int h) { }
            @Override public boolean onSurfaceTextureDestroyed(android.graphics.SurfaceTexture st) {
                surfaceReady = false;
                if (player != null) {
                    try { player.setSurface(null); } catch (Exception ignored) { }
                }
                if (videoSurface != null) {
                    videoSurface.release();
                    videoSurface = null;
                }
                return true;
            }
            @Override public void onSurfaceTextureUpdated(android.graphics.SurfaceTexture st) { }
        });
        playerFrame.addView(videoView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        videoView.setOnTouchListener(this::handlePlayerTouch);

        gestureHint = new TextView(this);
        gestureHint.setTextColor(Color.WHITE);
        gestureHint.setTextSize(15);
        gestureHint.setTypeface(Typeface.DEFAULT_BOLD);
        gestureHint.setGravity(Gravity.CENTER);
        gestureHint.setPadding(dp(12), dp(7), dp(12), dp(7));
        gestureHint.setBackground(box(0xB8000000, 0x66FFFFFF));
        gestureHint.setVisibility(View.GONE);
        FrameLayout.LayoutParams hintParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER);
        playerFrame.addView(gestureHint, hintParams);

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        center.addView(right, new LinearLayout.LayoutParams(dp(94),
                ViewGroup.LayoutParams.MATCH_PARENT));
        sideButton(right, "Play\nPause", this::togglePlay, 1.35f);
        sideButton(right, "Speed", this::chooseSpeed, 1f);
        sideButton(right, "Delete\nOutside\nFrames", () -> toast("Frame editing: later stage"), 1f);
        sideButton(right, "Frame\nDelete", () -> toast("Frame editing: later stage"), 1f);

        LinearLayout controls = horizontal();
        controlButton(controls, ".Up\n.Between\n.Down", () -> toast("Move frames: later stage"));
        controlButton(controls, "Search 🔎\nBy\nPhoto", () -> toast("Search by photo: later stage"));
        controlButton(controls, ".Lines\nNumbers", () -> toast("Line numbers: later stage"));
        controlButton(controls, "Time\nLines", () -> toast("Timeline: later stage"));
        controlButton(controls, "Select\nAll", () -> toast("Frame selection: later stage"));
        controlButton(controls, "Inverse\nSelected", () -> toast("Frame selection: later stage"));
        controlButton(controls, "Unselect\nAll", () -> toast("Frame selection: later stage"));
        controlButton(controls, "All\nVideos", this::showAllVideos);
        controlButton(controls, "All\nView", this::showAllVideos);
        root.addView(controls);

        status = new TextView(this);
        status.setText("Import videos to begin");
        status.setTextColor(Color.WHITE);
        status.setTextSize(10);
        status.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        status.setPadding(dp(5), 0, dp(5), 0);
        status.setBackgroundColor(Color.rgb(20, 34, 57));
        root.addView(status, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(18)));

        FrameLayout storyboardArea = new FrameLayout(this);
        storyboardArea.setBackgroundColor(Color.rgb(9, 22, 44));
        root.addView(storyboardArea, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.42f));
        storyboardScroll = new ScrollView(this);
        storyboardScroll.setVerticalScrollBarEnabled(true);
        storyboardScroll.setScrollbarFadingEnabled(false);
        storyboardArea.addView(storyboardScroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        storyboard = new GridLayout(this);
        storyboard.setColumnCount(COLUMNS);
        storyboardScroll.addView(storyboard);
        buildStoryboard();
    }

    private void buildStoryboard() {
        if (storyboard == null) return;
        storyboard.removeAllViews();
        for (int i = 0; i < 120; i++) {
            FrameLayout tile = new FrameLayout(this);
            tile.setBackground(box(Color.rgb(18, 39, 70), Color.rgb(66, 91, 128)));
            TextView play = new TextView(this);
            play.setText("▶");
            play.setTextSize(28);
            play.setTextColor(Color.rgb(164, 190, 226));
            play.setGravity(Gravity.CENTER);
            tile.addView(play, new FrameLayout.LayoutParams(-1, -1));
            TextView number = new TextView(this);
            number.setText(String.valueOf(i + 1));
            number.setTextSize(9);
            number.setTextColor(Color.WHITE);
            number.setGravity(Gravity.BOTTOM | Gravity.START);
            number.setPadding(dp(2), 0, 0, dp(1));
            tile.addView(number);
            GridLayout.LayoutParams p = new GridLayout.LayoutParams(
                    GridLayout.spec(GridLayout.UNDEFINED, 1f),
                    GridLayout.spec(GridLayout.UNDEFINED, 1f));
            p.width = 0;
            p.height = dp(79);
            p.setMargins(dp(1), dp(1), dp(1), dp(1));
            tile.setLayoutParams(p);
            storyboard.addView(tile);
        }
    }

    private void pickVideos() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.setType("video/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(intent, PICK_VIDEOS);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != PICK_VIDEOS || resultCode != RESULT_OK || data == null) return;
        ArrayList<Uri> incoming = new ArrayList<>();
        if (data.getClipData() != null) {
            for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                incoming.add(data.getClipData().getItemAt(i).getUri());
            }
        } else if (data.getData() != null) {
            incoming.add(data.getData());
        }
        if (incoming.isEmpty()) return;

        releasePlayer();
        videos.clear();
        videoNames.clear();
        for (Uri uri : incoming) {
            try {
                getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) { }
            videos.add(uri);
            videoNames.add(readName(uri));
        }
        currentVideo = 0;
        updateStatus();
        if (surfaceReady) playCurrent();
        toast(videos.size() + " video(s) imported");
    }

    private String readName(Uri uri) {
        String name = uri.getLastPathSegment();
        try (android.database.Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int index = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (index >= 0) name = c.getString(index);
            }
        } catch (Exception ignored) { }
        return name == null ? "Video" : name;
    }

    private void playCurrent() {
        if (videos.isEmpty() || !surfaceReady || videoSurface == null) return;
        releasePlayer();
        try {
            player = new MediaPlayer();
            player.setSurface(videoSurface);
            player.setAudioStreamType(AudioManager.STREAM_MUSIC);
            player.setOnPreparedListener(mp -> {
                applySpeed();
                mp.start();
                updateStatus();
            });
            player.setOnCompletionListener(mp -> nextVideo());
            player.setOnErrorListener((mp, what, extra) -> {
                toast("This video format is not supported.");
                return true;
            });
            player.setDataSource(this, videos.get(currentVideo));
            player.prepareAsync();
            updateStatus();
        } catch (Exception e) {
            releasePlayer();
            toast("Could not open this video.");
        }
    }

    private void releasePlayer() {
        if (player != null) {
            try { player.setOnCompletionListener(null); } catch (Exception ignored) { }
            try { player.stop(); } catch (Exception ignored) { }
            try { player.reset(); } catch (Exception ignored) { }
            try { player.release(); } catch (Exception ignored) { }
            player = null;
        }
    }

    private void togglePlay() {
        if (videos.isEmpty()) {
            pickVideos();
            return;
        }
        if (player == null) {
            playCurrent();
        } else {
            try {
                if (player.isPlaying()) player.pause();
                else player.start();
            } catch (Exception ignored) { }
        }
        updateStatus();
    }

    private void restart() {
        if (player == null) return;
        try {
            player.seekTo(0);
            player.start();
        } catch (Exception ignored) { }
    }

    private void seekBy(int amount) {
        if (player == null) return;
        try {
            int target = Math.max(0, Math.min(player.getDuration(), player.getCurrentPosition() + amount));
            player.seekTo(target);
        } catch (Exception ignored) { }
    }

    private void nextVideo() {
        if (videos.isEmpty()) return;
        currentVideo = (currentVideo + 1) % videos.size();
        playCurrent();
        updateStatus();
    }

    private void chooseSpeed() {
        final String[] labels = {"0.25x", "0.5x", "0.75x", "1.0x", "1.25x", "1.5x", "2.0x"};
        final float[] values = {0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f};
        new AlertDialog.Builder(this).setTitle("Playback speed")
                .setItems(labels, (dialog, which) -> {
                    playbackSpeed = values[which];
                    applySpeed();
                    updateStatus();
                }).show();
    }

    private void applySpeed() {
        if (player == null || Build.VERSION.SDK_INT < 23) return;
        try {
            if (player.isPlaying()) {
                player.setPlaybackParams(player.getPlaybackParams().setSpeed(playbackSpeed));
            } else {
                player.setPlaybackParams(player.getPlaybackParams().setSpeed(playbackSpeed));
            }
        } catch (Exception ignored) { }
    }

    private boolean handlePlayerTouch(View view, MotionEvent event) {
        float x = event.getX();
        float y = event.getY();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = x;
                downY = y;
                gestureMode = x < view.getWidth() / 2f ? 1 : 2;
                startingBrightness = getCurrentBrightness();
                AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
                startingVolume = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                gestureActive = true;
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!gestureActive) return true;
                float delta = downY - y;
                if (gestureMode == 1) {
                    float value = clamp(startingBrightness + delta / Math.max(1f, view.getHeight()), 0.03f, 1f);
                    setBrightness(value);
                    showHint("☼  Brightness  " + Math.round(value * 100) + "%");
                } else {
                    AudioManager audio = (AudioManager) getSystemService(AUDIO_SERVICE);
                    int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                    int value = Math.round(startingVolume + (delta / Math.max(1f, view.getHeight())) * max);
                    value = Math.max(0, Math.min(max, value));
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0);
                    showHint("♪  Volume  " + Math.round(value * 100f / Math.max(1, max)) + "%");
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                gestureActive = false;
                handler.removeCallbacks(hideHint);
                handler.postDelayed(hideHint, 900);
                view.performClick();
                return true;
        }
        return true;
    }

    private float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }

    private float getCurrentBrightness() {
        float value = getWindow().getAttributes().screenBrightness;
        if (value < 0) value = 0.5f;
        return value;
    }

    private void setBrightness(float value) {
        WindowManager.LayoutParams params = getWindow().getAttributes();
        params.screenBrightness = value;
        getWindow().setAttributes(params);
    }

    private void showHint(String text) {
        gestureHint.setText(text);
        gestureHint.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideHint);
    }

    private void removeCurrentVideo() {
        if (videos.isEmpty()) {
            toast("No video loaded.");
            return;
        }
        new AlertDialog.Builder(this).setTitle("Remove current video?")
                .setMessage(videoNames.get(currentVideo))
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Remove", (d, w) -> {
                    releasePlayer();
                    videos.remove(currentVideo);
                    videoNames.remove(currentVideo);
                    if (currentVideo >= videos.size()) currentVideo = Math.max(0, videos.size() - 1);
                    if (!videos.isEmpty()) playCurrent();
                    updateStatus();
                }).show();
    }

    private void showAllVideos() {
        if (videos.isEmpty()) {
            toast("No videos imported.");
            return;
        }
        String[] names = videoNames.toArray(new String[0]);
        new AlertDialog.Builder(this).setTitle("All Videos")
                .setItems(names, (d, which) -> {
                    currentVideo = which;
                    playCurrent();
                    updateStatus();
                }).show();
    }

    private void showVideoInfo() {
        if (videos.isEmpty()) toast("No video loaded.");
        else toast(videoNames.get(currentVideo));
    }

    private void showTracks() {
        new AlertDialog.Builder(this).setTitle("Tracks")
                .setItems(new String[]{"Import video(s)", "Audio and subtitles (later stage)"},
                        (d, which) -> { if (which == 0) pickVideos(); })
                .show();
    }

    private void updateStatus() {
        if (status == null) return;
        if (videos.isEmpty()) {
            status.setText("Import videos to begin");
        } else {
            String state = player != null && safeIsPlaying() ? "Playing" : "Paused";
            status.setText(String.format(Locale.US, "%d / %d  •  %s  •  %s  •  %.2fx",
                    currentVideo + 1, videos.size(), videoNames.get(currentVideo), state, playbackSpeed));
        }
    }

    private boolean safeIsPlaying() {
        try { return player != null && player.isPlaying(); }
        catch (Exception e) { return false; }
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (player != null && safeIsPlaying()) {
            try { player.pause(); } catch (Exception ignored) { }
        }
        updateStatus();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        releasePlayer();
        if (videoSurface != null) {
            videoSurface.release();
            videoSurface = null;
        }
        super.onDestroy();
    }
}
