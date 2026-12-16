import { useCallback, useEffect, useRef, useState } from 'react';
import { chunkAudioUrl, requestPriority } from './api';
import type { ChunkState, PublicJob } from './types';
import { clamp, isIOS } from './utils';
import { loadYouTubeApi } from './youtube';

export function findChunkIndex(chunks: ChunkState[], time: number): number {
  for (let i = chunks.length - 1; i >= 0; i -= 1) {
    if (time >= chunks[i].start - 0.05) return i;
  }
  return 0;
}

const VOLUME_KEY = 'youtube-dub.original-volume';
const DRIFT_LIMIT = 0.3;

function readStoredVolume(): number {
  try {
    const raw = window.localStorage.getItem(VOLUME_KEY);
    if (raw !== null) {
      const value = Number(raw);
      if (Number.isFinite(value) && value >= 0 && value <= 100) return Math.round(value);
    }
  } catch {
    // localStorage có thể bị chặn
  }
  return 15;
}

function ytErrorMessage(code: unknown): string {
  switch (Number(code)) {
    case 2:
      return 'Link video không hợp lệ với trình phát YouTube.';
    case 5:
      return 'Trình phát YouTube không phát được video này trên trình duyệt hiện tại.';
    case 100:
      return 'Video không tồn tại, đã bị xoá hoặc đang để riêng tư.';
    case 101:
    case 150:
      return 'Chủ video không cho phép nhúng. Hãy tải file lên thay thế.';
    default:
      return 'YouTube không phát được video này. Hãy thử tải file lên thay thế.';
  }
}

export function useDubPlayer(job: PublicJob) {
  const [time, setTime] = useState(0);
  const [playing, setPlaying] = useState(false);
  const [activeIndex, setActiveIndex] = useState(0);
  const [playerReady, setPlayerReady] = useState(false);
  const [nativeReady, setNativeReady] = useState(false);
  const [playbackRate, setPlaybackRateState] = useState(1);
  const [volume, setVolumeState] = useState<number>(readStoredVolume);
  const [iosFallback, setIosFallbackState] = useState<boolean>(() => isIOS());
  const [playerError, setPlayerError] = useState<string | null>(null);
  const [scrubbing, setScrubbingState] = useState<number | null>(null);
  const [retryNonce, setRetryNonce] = useState(0);

  const containerRef = useRef<HTMLDivElement | null>(null);
  const ytRef = useRef<any>(null);
  const nativeRef = useRef<HTMLMediaElement | null>(null);
  const dubRef = useRef<HTMLAudioElement | null>(null);
  const nextRef = useRef<HTMLAudioElement | null>(null);

  const jobRef = useRef(job);
  const timeRef = useRef(0);
  const playingRef = useRef(false);
  const activeIndexRef = useRef(0);
  const rateRef = useRef(1);
  const volumeRef = useRef(volume);
  const iosFallbackRef = useRef(iosFallback);
  const readyRef = useRef(false);
  const resumeAtRef = useRef(0);
  const forceSyncRef = useRef(false);
  const scrubRef = useRef<number | null>(null);
  const priorityRef = useRef<{ key: string; at: number }>({ key: '', at: 0 });

  jobRef.current = job;
  volumeRef.current = volume;
  iosFallbackRef.current = iosFallback;
  const ready = job.isUpload ? nativeReady : playerReady;
  readyRef.current = ready;

  const setNativeElement = useCallback((el: HTMLMediaElement | null) => {
    nativeRef.current = el;
  }, []);

  const readSourceTime = useCallback((): number => {
    const j = jobRef.current;
    if (!j.isUpload) {
      const p = ytRef.current;
      if (p && typeof p.getCurrentTime === 'function') {
        try {
          const t = Number(p.getCurrentTime());
          if (Number.isFinite(t) && t >= 0) return t;
        } catch {
          // player chưa sẵn sàng
        }
      }
    } else {
      const n = nativeRef.current;
      if (n) {
        const t = Number(n.currentTime);
        if (Number.isFinite(t) && t >= 0) return t;
      }
    }
    return timeRef.current;
  }, []);

  // Tạo trình phát YouTube (hoặc tạo lại khi bật/tắt chế độ iOS).
  useEffect(() => {
    if (job.isUpload) return undefined;
    let cancelled = false;
    let player: any = null;
    const container = containerRef.current;
    setPlayerReady(false);
    setPlaying(false);
    playingRef.current = false;
    setPlayerError(null);
    dubRef.current?.pause();
    if (!container) return undefined;
    container.innerHTML = '';
    const host = document.createElement('div');
    host.className = 'yt-host';
    container.appendChild(host);

    loadYouTubeApi()
      .then((YT) => {
        if (cancelled) return;
        player = new YT.Player(host, {
          videoId: job.videoId,
          width: '100%',
          height: '100%',
          playerVars: {
            autoplay: 0,
            controls: iosFallback ? 1 : 0,
            disablekb: iosFallback ? 0 : 1,
            playsinline: 1,
            modestbranding: 1,
            rel: 0,
            fs: 0,
            iv_load_policy: 3,
            enablejsapi: 1,
            origin: window.location.origin,
          },
          events: {
            onReady: () => {
              if (cancelled) return;
              ytRef.current = player;
              try {
                if (!iosFallbackRef.current) player.setVolume(volumeRef.current);
                if (resumeAtRef.current > 0) {
                  player.seekTo(resumeAtRef.current, true);
                  timeRef.current = resumeAtRef.current;
                  setTime(resumeAtRef.current);
                  resumeAtRef.current = 0;
                  forceSyncRef.current = true;
                }
              } catch {
                // bỏ qua
              }
              setPlayerReady(true);
            },
            onStateChange: (event: any) => {
              if (cancelled) return;
              const state = Number(event?.data);
              if (state === 0) {
                const duration = jobRef.current.duration;
                timeRef.current = duration;
                if (scrubRef.current === null) setTime(duration);
                const last = Math.max(0, jobRef.current.chunks.length - 1);
                activeIndexRef.current = last;
                setActiveIndex(last);
              }
            },
            onError: (event: any) => {
              if (!cancelled) setPlayerError(ytErrorMessage(event?.data));
            },
          },
        });
        if (!cancelled) ytRef.current = player;
      })
      .catch((error: unknown) => {
        if (!cancelled) {
          setPlayerError(
            error instanceof Error
              ? error.message
              : 'Không tải được YouTube. Hãy kiểm tra mạng hoặc tải file lên thay thế.',
          );
        }
      });

    return () => {
      cancelled = true;
      try {
        player?.destroy?.();
      } catch {
        // bỏ qua
      }
      if (ytRef.current === player) ytRef.current = null;
      container.innerHTML = '';
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [job.id, job.videoId, job.isUpload, iosFallback, retryNonce]);

  // Nạp audio của khối đang phát.
  const activeChunk = job.chunks[activeIndex];
  const activeStatus = activeChunk?.status;
  useEffect(() => {
    const audio = dubRef.current;
    if (!audio) return;
    if (!activeChunk || activeStatus !== 'done') {
      if (audio.dataset.chunk !== undefined) {
        delete audio.dataset.chunk;
        delete audio.dataset.chunkKey;
        delete audio.dataset.chunkSrc;
        audio.pause();
        audio.removeAttribute('src');
        audio.load();
      }
      return;
    }
    const key = `${job.id}:${activeIndex}`;
    if (audio.dataset.chunkKey === key) return;
    audio.dataset.chunkKey = key;
    audio.dataset.chunk = String(activeIndex);
    audio.src = chunkAudioUrl(job.id, activeIndex);
    audio.load();
    forceSyncRef.current = true;
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [job.id, activeIndex, activeStatus]);

  // Tải trước khối kế tiếp đã xong để chuyển khối không bị khựng.
  useEffect(() => {
    const next = nextRef.current;
    if (!next) return;
    const nextChunk = job.chunks.slice(activeIndex + 1).find((chunk) => chunk.status === 'done');
    const url = nextChunk ? chunkAudioUrl(job.id, nextChunk.index) : '';
    if (url) {
      if (next.dataset.src !== url) {
        next.dataset.src = url;
        next.src = url;
        next.load();
      }
    } else if (next.dataset.src) {
      delete next.dataset.src;
      next.removeAttribute('src');
      next.load();
    }
  }, [job.id, job.chunks, activeIndex]);

  // Vòng lặp chính: đọc thời gian, đổi khối, ưu tiên khối chưa xong, đồng bộ tiếng.
  useEffect(() => {
    let raf = 0;
    let lastShownTime = -1;
    let lastShownAt = 0;
    let lastPlayAttempt = 0;

    const tick = (now: number) => {
      raf = window.requestAnimationFrame(tick);
      const j = jobRef.current;

      // 1) Trạng thái phát thực tế từ YouTube / media gốc
      if (!j.isUpload) {
        const p = ytRef.current;
        if (p && typeof p.getPlayerState === 'function') {
          let state = -1;
          try {
            state = Number(p.getPlayerState());
          } catch {
            state = -1;
          }
          const active = state === 1;
          if (active !== playingRef.current) {
            playingRef.current = active;
            setPlaying(active);
            if (active) forceSyncRef.current = true;
            else dubRef.current?.pause();
          }
        }
      } else {
        const n = nativeRef.current;
        if (n) {
          const active = !n.paused && !n.ended;
          if (active !== playingRef.current) {
            playingRef.current = active;
            setPlaying(active);
            if (active) forceSyncRef.current = true;
            else dubRef.current?.pause();
          }
        }
      }

      // 2) Thời gian hiện tại của video
      const current = readSourceTime();
      if (!Number.isFinite(current)) return;
      timeRef.current = current;

      const idx = findChunkIndex(j.chunks, current);
      if (idx !== activeIndexRef.current) {
        activeIndexRef.current = idx;
        setActiveIndex(idx);
      }
      // Khối đang xem mà chưa xong thì xin ưu tiên (gửi lại mỗi 5 giây nếu lỡ request).
      const currentChunk = j.chunks[idx];
      if (currentChunk && currentChunk.status === 'pending') {
        const pkey = `${j.id}:${idx}`;
        const nowMs = Date.now();
        if (priorityRef.current.key !== pkey || nowMs - priorityRef.current.at > 5000) {
          priorityRef.current = { key: pkey, at: nowMs };
          void requestPriority(j.id, idx).catch(() => undefined);
        }
      }

      if (scrubRef.current === null) {
        if (
          Math.abs(current - lastShownTime) >= 0.06 ||
          now - lastShownAt >= 250 ||
          !playingRef.current
        ) {
          lastShownTime = current;
          lastShownAt = now;
          setTime(current);
        }
      }

      // 3) Đồng bộ âm thanh lồng tiếng với timeline
      const audio = dubRef.current;
      if (!audio) return;
      if (scrubRef.current !== null) {
        if (!audio.paused) audio.pause();
        return;
      }
      const chunk = j.chunks[idx];
      const offset = current - (chunk ? chunk.start : 0);
      const hasAudio =
        !!chunk &&
        chunk.status === 'done' &&
        audio.dataset.chunk === String(idx) &&
        audio.readyState >= 1;
      if (!hasAudio) {
        if (!audio.paused) audio.pause();
        return;
      }

      const rate = rateRef.current;
      if (Math.abs(audio.playbackRate - rate) > 0.001) {
        try {
          audio.playbackRate = rate;
        } catch {
          // bỏ qua
        }
      }
      const duration =
        Number.isFinite(audio.duration) && audio.duration > 0 ? audio.duration : offset;
      const target = clamp(offset, 0, Math.max(0, duration - 0.08));
      const diff = audio.currentTime - target;

      if (playingRef.current) {
        if (forceSyncRef.current || Math.abs(diff) > DRIFT_LIMIT) {
          forceSyncRef.current = false;
          if (Math.abs(diff) > 0.06) {
            try {
              audio.currentTime = target;
            } catch {
              // bỏ qua
            }
          }
        }
        if (audio.paused && offset < duration - 0.05) {
          if (now - lastPlayAttempt > 300) {
            lastPlayAttempt = now;
            void audio.play().catch(() => undefined);
          }
        }
      } else {
        if (!audio.paused) audio.pause();
        if (Math.abs(diff) > 0.2 || forceSyncRef.current) {
          forceSyncRef.current = false;
          try {
            audio.currentTime = target;
          } catch {
            // bỏ qua
          }
        }
      }
    };

    raf = window.requestAnimationFrame(tick);
    return () => window.cancelAnimationFrame(raf);
  }, [readSourceTime]);

  // Áp dụng âm lượng video gốc.
  useEffect(() => {
    const j = jobRef.current;
    if (!j.isUpload) {
      const p = ytRef.current;
      if (p && typeof p.setVolume === 'function' && !iosFallbackRef.current) {
        try {
          p.setVolume(volume);
        } catch {
          // bỏ qua
        }
      }
    } else {
      const n = nativeRef.current;
      if (n) {
        try {
          n.volume = clamp(volume / 100, 0, 1);
        } catch {
          // bỏ qua
        }
      }
    }
  }, [volume, iosFallback, playerReady, ready]);

  const setVolume = useCallback((value: number) => {
    const next = clamp(Math.round(value), 0, 100);
    volumeRef.current = next;
    setVolumeState(next);
    try {
      window.localStorage.setItem(VOLUME_KEY, String(next));
    } catch {
      // bỏ qua
    }
  }, []);

  const setPlaybackRate = useCallback((value: number) => {
    rateRef.current = value;
    setPlaybackRateState(value);
    const p = ytRef.current;
    if (p && typeof p.setPlaybackRate === 'function') {
      try {
        p.setPlaybackRate(value);
      } catch {
        // bỏ qua
      }
    }
    const n = nativeRef.current;
    if (n) {
      try {
        n.playbackRate = value;
      } catch {
        // bỏ qua
      }
    }
    const audio = dubRef.current;
    if (audio) {
      try {
        audio.playbackRate = value;
      } catch {
        // bỏ qua
      }
    }
  }, []);

  const seekTo = useCallback((value: number) => {
    const j = jobRef.current;
    const max = j.duration > 0 ? j.duration : Math.max(0, value);
    const t = clamp(value, 0, max);
    timeRef.current = t;
    if (scrubRef.current === null) setTime(t);
    const idx = findChunkIndex(j.chunks, t);
    if (idx !== activeIndexRef.current) {
      activeIndexRef.current = idx;
      setActiveIndex(idx);
    }
    forceSyncRef.current = true;
    if (j.isUpload) {
      const n = nativeRef.current;
      if (n) {
        try {
          n.currentTime = t;
        } catch {
          // bỏ qua
        }
      }
    } else {
      const p = ytRef.current;
      if (p && typeof p.seekTo === 'function') {
        try {
          p.seekTo(t, true);
        } catch {
          // bỏ qua
        }
      }
    }
  }, []);

  const primeDub = useCallback((atTime: number) => {
    const audio = dubRef.current;
    const j = jobRef.current;
    if (!audio) return;
    const idx = findChunkIndex(j.chunks, atTime);
    const chunk = j.chunks[idx];
    if (!chunk || chunk.status !== 'done') return;
    if (audio.dataset.chunk !== String(idx) || audio.readyState < 1) return;
    const duration =
      Number.isFinite(audio.duration) && audio.duration > 0 ? audio.duration : atTime - chunk.start;
    try {
      audio.currentTime = clamp(atTime - chunk.start, 0, Math.max(0, duration - 0.08));
      audio.playbackRate = rateRef.current;
      void audio.play().catch(() => undefined);
    } catch {
      // bỏ qua
    }
  }, []);

  const togglePlay = useCallback(() => {
    const j = jobRef.current;
    if (!readyRef.current) return;
    setPlayerError(null);
    if (playingRef.current) {
      if (j.isUpload) nativeRef.current?.pause();
      else {
        try {
          ytRef.current?.pauseVideo?.();
        } catch {
          // bỏ qua
        }
      }
      playingRef.current = false;
      setPlaying(false);
      dubRef.current?.pause();
      return;
    }
    let t = timeRef.current;
    if (j.duration > 0 && t >= j.duration - 0.3) {
      seekTo(0);
      t = 0;
    }
    primeDub(t);
    if (j.isUpload) {
      const n = nativeRef.current;
      if (n) {
        try {
          n.playbackRate = rateRef.current;
        } catch {
          // bỏ qua
        }
        void n.play().catch(() => {
          setPlayerError('Không phát được file media. Hãy thử bấm phát lại.');
        });
      }
    } else {
      try {
        ytRef.current?.playVideo?.();
      } catch {
        setPlayerError('Không điều khiển được YouTube. Hãy thử bật chế độ iOS.');
      }
    }
  }, [primeDub, seekTo]);

  // Kéo thanh tua: tạm dừng đồng bộ tiếng cho tới khi thả tay.
  const scrubTo = useCallback((value: number) => {
    scrubRef.current = value;
    setScrubbingState(value);
  }, []);

  const commitScrub = useCallback(() => {
    const value = scrubRef.current;
    scrubRef.current = null;
    setScrubbingState(null);
    if (value !== null) seekTo(value);
  }, [seekTo]);

  const setIosFallback = useCallback(
    (value: boolean) => {
      if (value === iosFallbackRef.current) return;
      resumeAtRef.current = readSourceTime();
      setIosFallbackState(value);
    },
    [readSourceTime],
  );

  const handleNativeLoaded = useCallback(() => {
    const n = nativeRef.current;
    if (n) {
      try {
        n.volume = clamp(volumeRef.current / 100, 0, 1);
        n.playbackRate = rateRef.current;
      } catch {
        // bỏ qua
      }
    }
    forceSyncRef.current = true;
    setNativeReady(true);
  }, []);

  const handleNativeError = useCallback(() => {
    setPlayerError(
      'Không phát được file media gốc trên trình duyệt này. Bản lồng tiếng vẫn có thể tải về khi xử lý xong.',
    );
  }, []);

  const retryYouTube = useCallback(() => {
    setPlayerError(null);
    setRetryNonce((value) => value + 1);
  }, []);

  return {
    containerRef,
    nativeRef,
    dubRef,
    nextRef,
    setNativeElement,
    time,
    playing,
    activeIndex,
    activeChunk,
    ready,
    playbackRate,
    volume,
    iosFallback,
    playerError,
    scrubbing,
    setVolume,
    setPlaybackRate,
    seekTo,
    togglePlay,
    scrubTo,
    commitScrub,
    setIosFallback,
    handleNativeLoaded,
    handleNativeError,
    retryYouTube,
  };
}
