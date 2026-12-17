package com.loctieng.youtube;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;

import java.io.File;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Phát audio lồng tiếng đã tải về và đồng bộ với vị trí video YouTube (lấy từ MediaSession).
 *
 * - Giọng Việt phát trên luồng media bình thường (USAGE_MEDIA + CONTENT_TYPE_SPEECH).
 * - Khi đang đọc, xin audio focus AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK để YouTube tự hạ âm lượng
 *   gốc (duck) chứ không sửa trực tiếp âm lượng hệ thống. Trên máy không bật accessibility volume
 *   riêng, STREAM_ACCESSIBILITY bị alias về STREAM_MUSIC; cách mute STREAM_MUSIC cũ vì vậy làm
 *   câm luôn cả giọng đọc.
 * - Nhả audio focus khi YouTube dừng hoặc hết đoạn để âm gốc trở lại bình thường.
 * - Mỗi 40ms ước lượng vị trí video, tính độ lệch so với audio và seek lại nếu lệch > 180ms.
 */
final class DubAudioEngine {
    static final class Playback {
        final int state;
        final long posMs;
        final long updateAt; // elapsedRealtime lúc MediaSession cập nhật vị trí (hoặc lúc lấy)
        final float speed;
        final long capturedAt;
        final double durationSec;

        Playback(int state, long posMs, long updateAt, float speed, long capturedAt, double durationSec) {
            this.state = state;
            this.posMs = Math.max(0, posMs);
            this.updateAt = updateAt;
            this.speed = speed > 0.05f ? speed : 1f;
            this.capturedAt = capturedAt;
            this.durationSec = durationSec;
        }
    }

    private static final long TICK_MS = 40;
    private static final long IDLE_TICK_MS = 180;
    private static final double DRIFT_LIMIT_SEC = 0.18;

    private final Context context;
    private final AudioManager audioManager;
    private final AudioAttributes dubAttributes;
    private final AudioManager.OnAudioFocusChangeListener focusListener;
    private final Object audioFocusRequest;
    private final HandlerThread thread;
    private final Handler handler;

    private volatile DubApi.Job job;
    private volatile Playback playback;
    private volatile int currentChunkIndex = 0;
    private volatile boolean destroyed = false;

    // Chỉ dùng trên sync thread
    private MediaPlayer player;
    private String loadedJobId;
    private int loadedIndex = -1;
    private boolean pendingSeek = false;
    private long lastSeekAt = 0;
    private float playerSpeed = 1f;
    private long lastLoadAttemptAt = 0;
    private String failedJobId = "";
    private int failedIndex = -1;
    private long lastSpeedTryAt = 0;
    private boolean hasAudioFocus = false;
    private long lastFocusTryAt = 0;
    private long focusBlockedUntil = 0;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (destroyed) return;
            long next = TICK_MS;
            try {
                next = step();
            } catch (Throwable ignored) {
                // Giữ vòng lặp luôn sống
            }
            if (!destroyed) handler.postDelayed(this, next);
        }
    };

    DubAudioEngine(Context context) {
        this.context = context.getApplicationContext();
        this.audioManager = (AudioManager) this.context.getSystemService(Context.AUDIO_SERVICE);
        this.dubAttributes = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build();
        this.thread = new HandlerThread("dub-audio-sync");
        this.thread.start();
        this.handler = new Handler(thread.getLooper());
        this.focusListener = new AudioManager.OnAudioFocusChangeListener() {
            @Override
            public void onAudioFocusChange(final int focusChange) {
                if (destroyed) return;
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (focusChange == AudioManager.AUDIOFOCUS_LOSS) {
                            hasAudioFocus = false;
                            focusBlockedUntil = SystemClock.elapsedRealtime() + 2000;
                            pausePlayer();
                        }
                    }
                });
            }
        };
        Object request = null;
        if (Build.VERSION.SDK_INT >= 26) {
            request = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(dubAttributes)
                    .setOnAudioFocusChangeListener(focusListener)
                    .build();
        }
        this.audioFocusRequest = request;
    }

    void start() {
        handler.postDelayed(tick, 80);
    }

    void setJob(DubApi.Job nextJob) {
        final String nextId = nextJob == null ? null : nextJob.id;
        final String previousId = job == null ? null : job.id;
        job = nextJob;
        if (nextJob == null) {
            currentChunkIndex = 0;
        } else if (previousId == null || !previousId.equals(nextId)) {
            currentChunkIndex = 0;
        }
        handler.post(new Runnable() {
            @Override
            public void run() {
                if (loadedJobId != null && !loadedJobId.equals(nextId)) {
                    releasePlayer();
                }
                if (nextId == null && loadedJobId != null) {
                    releasePlayer();
                }
            }
        });
    }

    void setPlayback(Playback next) {
        playback = next;
    }

    int getCurrentChunkIndex() {
        return currentChunkIndex;
    }

    // Thư mục cache "dub3": audio server đã đổi cách ghép (v5) và app đổi cách đồng bộ;
    // bỏ hoàn toàn khối cũ trong "dub2" để không phát lại file lệch/cắt tiếng.
    static final String CACHE_DIR_NAME = "dub3";

    File chunkFile(String jobId, int index) {
        File dir = new File(new File(context.getCacheDir(), CACHE_DIR_NAME), safeName(jobId));
        return new File(dir, "chunk_" + index + ".mp3");
    }

    static String safeName(String value) {
        if (value == null) return "unknown";
        return value.replaceAll("[^A-Za-z0-9_-]", "_");
    }

    void shutdown() {
        if (destroyed) return;
        destroyed = true;
        handler.removeCallbacksAndMessages(null);
        final CountDownLatch latch = new CountDownLatch(1);
        handler.post(new Runnable() {
            @Override
            public void run() {
                try {
                    releasePlayer();
                    releaseFocus();
                } finally {
                    latch.countDown();
                }
            }
        });
        try {
            latch.await(900, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        thread.quitSafely();
    }

    private static int findChunk(java.util.List<DubApi.Chunk> chunks, double pos) {
        for (int i = chunks.size() - 1; i >= 0; i--) {
            if (pos >= chunks.get(i).start) return i;
        }
        return 0;
    }

    private static double estimatePositionSec(Playback p, long nowMono) {
        long posMs = p.posMs;
        if (p.state == PlaybackState.STATE_PLAYING) {
            long base = p.updateAt > 0 ? p.updateAt : p.capturedAt;
            long elapsed = nowMono - base;
            if (elapsed > 0) {
                if (elapsed > 120000) elapsed = 120000;
                double speed = p.speed > 0.05f ? p.speed : 1.0;
                posMs += Math.round(elapsed * speed);
            }
        }
        return Math.max(0, posMs) / 1000.0;
    }

    private long step() {
        final DubApi.Job j = job;
        final Playback p = playback;
        if (j == null || j.chunks == null || j.chunks.isEmpty() || "error".equals(j.status) || p == null) {
            pausePlayer();
            releaseFocus();
            currentChunkIndex = 0;
            return IDLE_TICK_MS;
        }

        final long now = SystemClock.elapsedRealtime();
        double pos = estimatePositionSec(p, now);
        double dur = j.duration > 0 ? j.duration : p.durationSec;
        if (dur > 0) pos = Math.min(pos, Math.max(0, dur - 0.01));
        pos = Math.max(0, pos);

        final int idx = findChunk(j.chunks, pos);
        currentChunkIndex = idx;
        final DubApi.Chunk chunk = j.chunks.get(idx);
        final boolean ytPlaying = p.state == PlaybackState.STATE_PLAYING;

        if (!ytPlaying) {
            pausePlayer();
            releaseFocus();
            // Vẫn tua audio đang nạp tới vị trí đang xem (khi người dùng pause/ tua)
            double target = pos - chunk.start;
            if ("done".equals(chunk.status) && player != null
                    && j.id.equals(loadedJobId) && idx == loadedIndex && !pendingSeek) {
                if (target >= 0 && now - lastSeekAt > 250) {
                    double cur = safePositionSec();
                    if (Math.abs(cur - target) > 0.2) {
                        seekPlayer(target);
                        lastSeekAt = now;
                    }
                }
            }
            return IDLE_TICK_MS;
        }

        if (!"done".equals(chunk.status)) {
            pausePlayer();
            releaseFocus();
            return TICK_MS;
        }

        final File file = chunkFile(j.id, chunk.index);
        if (!file.exists() || file.length() <= 0) {
            pausePlayer();
            releaseFocus();
            return TICK_MS;
        }

        if (!j.id.equals(loadedJobId) || idx != loadedIndex || player == null) {
            if (j.id.equals(failedJobId) && idx == failedIndex && now - lastLoadAttemptAt < 1500) {
                pausePlayer();
                releaseFocus();
                return TICK_MS;
            }
            lastLoadAttemptAt = now;
            failedJobId = j.id;
            failedIndex = idx;
            if (!loadPlayer(file, j.id, idx)) {
                releaseFocus();
                return TICK_MS;
            }
            pendingSeek = true;
        }

        double target = pos - chunk.start;
        int pdurMs = -1;
        try {
            pdurMs = player.getDuration();
        } catch (Throwable ignored) {
        }
        if (pdurMs > 0) {
            double audioDur = pdurMs / 1000.0;
            if (target > audioDur + 0.15) {
                // Audio lồng tiếng của đoạn này ngắn hơn khoảng trống còn lại: nhả focus để
                // YouTube phát bình thường tới khi sang đoạn kế tiếp.
                pausePlayer();
                releaseFocus();
                return TICK_MS;
            }
            if (target > audioDur - 0.03) target = Math.max(0, audioDur - 0.03);
        }
        if (target < 0) target = 0;

        // Bám tốc độ phát của YouTube nếu người dùng đổi tốc độ trong app YouTube
        float wantSpeed = p.speed > 0.05f ? p.speed : 1.0f;
        if (wantSpeed < 0.25f) wantSpeed = 0.25f;
        if (wantSpeed > 2.5f) wantSpeed = 2.5f;
        if (Math.abs(wantSpeed - 1.0f) < 0.015f) wantSpeed = 1.0f;
        if (Math.abs(playerSpeed - wantSpeed) > 0.015f && now - lastSpeedTryAt > 400) {
            lastSpeedTryAt = now;
            if (isPlayerPlaying()) {
                try {
                    PlaybackParams params = player.getPlaybackParams();
                    params.setSpeed(wantSpeed);
                    params.setPitch(1.0f);
                    player.setPlaybackParams(params);
                    playerSpeed = wantSpeed;
                } catch (Throwable ignored) {
                    // Không đổi được tốc độ: vòng lặp vẫn tự seek bù độ lệch
                    playerSpeed = 1.0f;
                }
            }
        }

        double cur = safePositionSec();
        double drift = cur - target;
        boolean needSeek = pendingSeek || (Math.abs(drift) > DRIFT_LIMIT_SEC && now - lastSeekAt > 220);
        if (needSeek) {
            seekPlayer(target);
            pendingSeek = false;
            lastSeekAt = now;
        }

        if (!isPlayerPlaying()) {
            boolean within = pdurMs <= 0 || target < pdurMs / 1000.0 - 0.06;
            if (within) {
                // Xin focus trước khi đọc để YouTube hạ âm lượng gốc (duck), giọng Việt nổi rõ.
                ensureAudioFocus();
                try {
                    player.start();
                } catch (Throwable ignored) {
                }
            }
        } else {
            ensureAudioFocus();
        }
        return TICK_MS;
    }

    private void ensureAudioFocus() {
        if (audioManager == null || hasAudioFocus) return;
        long now = SystemClock.elapsedRealtime();
        if (now < focusBlockedUntil || now - lastFocusTryAt < 1500) return;
        lastFocusTryAt = now;
        try {
            int result;
            if (Build.VERSION.SDK_INT >= 26 && audioFocusRequest instanceof AudioFocusRequest) {
                result = audioManager.requestAudioFocus((AudioFocusRequest) audioFocusRequest);
            } else {
                result = audioManager.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC,
                        AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK);
            }
            if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                    || result == AudioManager.AUDIOFOCUS_REQUEST_DELAYED) {
                hasAudioFocus = true;
            } else {
                focusBlockedUntil = now + 1500;
            }
        } catch (Throwable ignored) {
            focusBlockedUntil = now + 1500;
        }
    }

    private void releaseFocus() {
        if (!hasAudioFocus) return;
        hasAudioFocus = false;
        if (audioManager == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 26 && audioFocusRequest instanceof AudioFocusRequest) {
                audioManager.abandonAudioFocusRequest((AudioFocusRequest) audioFocusRequest);
            } else {
                audioManager.abandonAudioFocus(focusListener);
            }
        } catch (Throwable ignored) {
        }
    }

    private boolean loadPlayer(File file, String jobId, int index) {
        releasePlayer();
        MediaPlayer mp = null;
        try {
            mp = new MediaPlayer();
            mp.setAudioAttributes(dubAttributes);
            mp.setDataSource(file.getAbsolutePath());
            mp.prepare();
            mp.setVolume(1.0f, 1.0f);
            final MediaPlayer created = mp;
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer mediaPlayer) {
                    // Vòng lặp sẽ tự phát hiện và xử lý khi cần
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer mediaPlayer, int what, int extra) {
                    if (player == created) {
                        releasePlayer();
                    }
                    releaseFocus();
                    return true;
                }
            });
            player = mp;
            loadedJobId = jobId;
            loadedIndex = index;
            playerSpeed = 1.0f;
            pendingSeek = true;
            return true;
        } catch (Throwable t) {
            if (mp != null) {
                try {
                    mp.release();
                } catch (Throwable ignored) {
                }
            }
            player = null;
            loadedJobId = null;
            loadedIndex = -1;
            return false;
        }
    }

    private double safePositionSec() {
        if (player == null) return 0;
        try {
            return player.getCurrentPosition() / 1000.0;
        } catch (Throwable t) {
            return 0;
        }
    }

    private boolean isPlayerPlaying() {
        if (player == null) return false;
        try {
            return player.isPlaying();
        } catch (Throwable t) {
            return false;
        }
    }

    private void seekPlayer(double targetSec) {
        if (player == null) return;
        long ms = Math.max(0, Math.round(targetSec * 1000));
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                player.seekTo(ms, MediaPlayer.SEEK_CLOSEST_SYNC);
            } else {
                player.seekTo((int) Math.min(ms, Integer.MAX_VALUE));
            }
        } catch (Throwable ignored) {
        }
    }

    private void pausePlayer() {
        if (player == null) return;
        try {
            if (player.isPlaying()) player.pause();
        } catch (Throwable ignored) {
        }
    }

    private void releasePlayer() {
        if (player == null) return;
        try {
            player.release();
        } catch (Throwable ignored) {
        }
        player = null;
        loadedJobId = null;
        loadedIndex = -1;
        pendingSeek = false;
        playerSpeed = 1.0f;
    }
}
