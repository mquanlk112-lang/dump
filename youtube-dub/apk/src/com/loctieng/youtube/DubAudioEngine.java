package com.loctieng.youtube;

import android.content.Context;
import android.media.AudioAttributes;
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
 * - Audio lồng tiếng phát bằng USAGE_ASSISTANCE_ACCESSIBILITY (luồng âm lượng Accessibility).
 * - Khi đang có tiếng Việt cho đoạn hiện tại: tạm tắt luồng STREAM_MUSIC (YouTube) để giọng AI
 *   thay thế tiếng gốc; khi YouTube dừng/đang chờ đoạn mới thì trả lại âm lượng cũ.
 * - Mỗi 40ms ước lượng vị trí video, tính độ lệch so với audio và seek lại nếu lệch > 120ms.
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
    private static final long IDLE_TICK_MS = 150;
    private static final double DRIFT_LIMIT_SEC = 0.12;

    private final Context context;
    private final AudioManager audioManager;
    private final HandlerThread thread;
    private final Handler handler;
    private final Object audioLock = new Object();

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

    // Bảo vệ bởi audioLock
    private boolean originalMuted = false;
    private int savedMusicVol = 0;
    private int savedAccVol = 0;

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
        this.thread = new HandlerThread("dub-audio-sync");
        this.thread.start();
        this.handler = new Handler(thread.getLooper());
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

    File chunkFile(String jobId, int index) {
        File dir = new File(new File(context.getCacheDir(), "dub"), safeName(jobId));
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
                    applyOriginalMuted(false);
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
        // Chắc chắn trả lại âm lượng dù sync thread bận
        synchronized (audioLock) {
            if (originalMuted) {
                restoreVolumesLocked();
            }
        }
        thread.quitSafely();
    }

    private static int findChunk(java.util.List<DubApi.Chunk> chunks, double pos) {
        for (int i = chunks.size() - 1; i >= 0; i--) {
            if (pos >= chunks.get(i).start - 0.05) return i;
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
            applyOriginalMuted(false);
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
            applyOriginalMuted(false);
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
            applyOriginalMuted(false);
            return TICK_MS;
        }

        final File file = chunkFile(j.id, chunk.index);
        if (!file.exists() || file.length() <= 0) {
            pausePlayer();
            applyOriginalMuted(false);
            return TICK_MS;
        }

        if (!j.id.equals(loadedJobId) || idx != loadedIndex || player == null) {
            if (j.id.equals(failedJobId) && idx == failedIndex && now - lastLoadAttemptAt < 1500) {
                pausePlayer();
                applyOriginalMuted(false);
                return TICK_MS;
            }
            lastLoadAttemptAt = now;
            failedJobId = j.id;
            failedIndex = idx;
            if (!loadPlayer(file, j.id, idx)) {
                applyOriginalMuted(false);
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
                // Audio lồng tiếng của đoạn này ngắn hơn khoảng trống còn lại: giữ im lặng, không bật lại tiếng gốc.
                pausePlayer();
                applyOriginalMuted(true);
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
        boolean needSeek = pendingSeek || (Math.abs(drift) > DRIFT_LIMIT_SEC && now - lastSeekAt > 300);
        if (needSeek) {
            seekPlayer(target);
            pendingSeek = false;
            lastSeekAt = now;
        }

        if (!isPlayerPlaying()) {
            boolean within = pdurMs <= 0 || target < pdurMs / 1000.0 - 0.06;
            if (within) {
                try {
                    player.start();
                } catch (Throwable ignored) {
                }
            }
        }
        // Đang trong đoạn đã có tiếng Việt và YouTube đang phát: tắt tiếng gốc
        applyOriginalMuted(true);
        return TICK_MS;
    }

    private boolean loadPlayer(File file, String jobId, int index) {
        releasePlayer();
        MediaPlayer mp = null;
        try {
            mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            mp.setDataSource(file.getAbsolutePath());
            mp.prepare();
            final MediaPlayer created = mp;
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer mediaPlayer) {
                    // Vòng lặp sẽ tự phát hiện và giữ im lặng/seek khi cần
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer mediaPlayer, int what, int extra) {
                    if (player == created) {
                        releasePlayer();
                    }
                    applyOriginalMuted(false);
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
                player.seekTo(ms, MediaPlayer.SEEK_CLOSEST);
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

    private void applyOriginalMuted(boolean mute) {
        if (audioManager == null) return;
        synchronized (audioLock) {
            if (mute == originalMuted) return;
            if (mute) {
                try {
                    savedMusicVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
                    savedAccVol = audioManager.getStreamVolume(AudioManager.STREAM_ACCESSIBILITY);
                    int musicMax = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                    int accMax = audioManager.getStreamMaxVolume(AudioManager.STREAM_ACCESSIBILITY);
                    int accTarget;
                    if (savedMusicVol <= 0) {
                        accTarget = savedAccVol > 0 ? savedAccVol : Math.max(1, accMax * 3 / 4);
                    } else {
                        accTarget = musicMax > 0 ? Math.round(savedMusicVol * accMax / (float) musicMax) : savedAccVol;
                    }
                    if (accMax > 0) {
                        if (accTarget <= 0) accTarget = 1;
                        if (accTarget > accMax) accTarget = accMax;
                        try {
                            audioManager.setStreamVolume(AudioManager.STREAM_ACCESSIBILITY, accTarget, 0);
                        } catch (Throwable ignored) {
                        }
                    }
                    boolean muted = false;
                    try {
                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0);
                        muted = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0;
                    } catch (Throwable ignored) {
                    }
                    if (!muted) {
                        try {
                            audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0);
                            muted = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0;
                        } catch (Throwable ignored) {
                        }
                    }
                    originalMuted = true;
                } catch (Throwable ignored) {
                    originalMuted = false;
                }
            } else {
                restoreVolumesLocked();
            }
        }
    }

    private void restoreVolumesLocked() {
        if (audioManager != null) {
            try {
                audioManager.setStreamVolume(AudioManager.STREAM_ACCESSIBILITY, savedAccVol, 0);
            } catch (Throwable ignored) {
            }
            try {
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, savedMusicVol, 0);
                if (savedMusicVol > 0 && audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) {
                    audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0);
                }
            } catch (Throwable ignored) {
            }
        }
        originalMuted = false;
    }
}
