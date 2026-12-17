import { useCallback, useEffect, useState } from 'react';
import { ApiError, changeVoice, createJob, getJob, retryChunk, uploadJob } from './api';
import DubbingView from './DubbingView';
import SearchBar, { type BusyKind } from './components/SearchBar';
import type { PublicJob, Voice } from './types';
import { formatRate, formatTime, languageName, sourceLabel, VOICE_LABELS } from './utils';

function messageOf(error: unknown): string {
  if (error instanceof Error && error.message) return error.message;
  return 'Có lỗi xảy ra. Vui lòng thử lại.';
}

function shouldPoll(job: PublicJob | null): boolean {
  if (!job) return false;
  if (job.status === 'analyzing') return true;
  if (job.status === 'ready') {
    return job.chunks.some((chunk) => chunk.status === 'pending' || chunk.status === 'processing');
  }
  return false;
}

function savedJobId(): string | null {
  try {
    return new URLSearchParams(window.location.search).get('job');
  } catch {
    return null;
  }
}

function jobStateLabel(status: PublicJob['status']): string {
  switch (status) {
    case 'analyzing':
      return 'Đang phân tích';
    case 'ready':
      return 'Đang lồng tiếng';
    case 'done':
      return 'Hoàn tất';
    default:
      return 'Lỗi phân tích';
  }
}

function BrandMark() {
  return (
    <span className="brand-mark" aria-hidden="true">
      <svg viewBox="0 0 32 32" width="28" height="28" fill="none">
        <path
          d="M5 7.6A2.6 2.6 0 0 1 7.6 5h11.8A2.6 2.6 0 0 1 22 7.6v8.8a2.6 2.6 0 0 1-2.6 2.6h-6.1l-4.8 3.6c-.7.5-1.7 0-1.7-.9V19a2.6 2.6 0 0 1-1.8-2.5V7.6Z"
          fill="#fff"
        />
        <path
          d="M11.2 9.2v5.6c0 .8.9 1.3 1.6.9l4.8-2.9c.7-.4.7-1.4 0-1.8l-4.8-2.9c-.7-.4-1.6.1-1.6.9Z"
          fill="#0866ff"
        />
        <circle cx="24.5" cy="20.5" r="3.5" fill="#5865f2" />
        <path d="M23 19.2v2.6l2.2-1.3L23 19.2Z" fill="#fff" />
      </svg>
    </span>
  );
}

function JobHeader({ job }: { job: PublicJob }) {
  const forceHours = job.duration >= 3600;
  const pct =
    job.progress.total > 0 ? Math.round((job.progress.done / job.progress.total) * 100) : 0;
  return (
    <div className="card job-header">
      <div className="job-title-row">
        <h2>{job.title || 'Video'}</h2>
        <span className={`job-state job-state--${job.status}`}>{jobStateLabel(job.status)}</span>
      </div>
      <div className="chips">
        {job.language && (
          <span className="chip">
            Ngôn ngữ gốc: <strong>{languageName(job.language)}</strong> ({job.language})
          </span>
        )}
        {job.sourceType !== 'unknown' && (
          <span className="chip">
            Nguồn lời nói: <strong>{sourceLabel(job.sourceType)}</strong>
          </span>
        )}
        {job.duration > 0 && (
          <span className="chip">
            Thời lượng: <strong>{formatTime(job.duration, forceHours)}</strong>
          </span>
        )}
        <span className="chip">
          Giọng: <strong>{VOICE_LABELS[job.voice]}</strong> · {formatRate(job.rate)}
        </span>
        {job.isUpload && (
          <span className="chip">
            File tải lên ({job.uploadKind === 'video' ? 'video' : 'audio'})
          </span>
        )}
      </div>
      {job.progress.total > 0 && (
        <div className="progress-row">
          <div
            className="progress-track"
            role="progressbar"
            aria-valuemin={0}
            aria-valuemax={job.progress.total}
            aria-valuenow={job.progress.done}
            aria-label="Tiến độ xử lý các khối"
          >
            <div className="progress-fill" style={{ width: `${pct}%` }} />
          </div>
          <span className="progress-label">
            {job.progress.done}/{job.progress.total} khối xong
          </span>
        </div>
      )}
    </div>
  );
}

function Intro() {
  return (
    <section className="card intro-card" id="guide">
      <div className="card-head">
        <div>
          <span className="section-kicker">Cách hoạt động</span>
          <h2>Ba bước, không cần API key</h2>
        </div>
        <span className="soft-tag">Google Translate + Whisper cục bộ</span>
      </div>
      <ol className="intro-steps">
        <li>
          <strong>Dán link hoặc tải file lên.</strong> YouTube, TikTok, Facebook, Dailymotion… mọi
          link yt-dlp hỗ trợ. Video có phụ đề sẽ dùng phụ đề gốc; không có thì tải audio và nhận
          dạng bằng Whisper cục bộ (hoặc Groq nếu có key). Video tiếng Việt sẽ được báo và bỏ qua.
        </li>
        <li>
          <strong>Dịch từng đoạn sang tiếng Việt.</strong> Dùng Gemini nếu có API key, hoặc Google
          Translate miễn phí khi không có key; bản dịch được viết gọn để vừa thời lượng từng đoạn.
        </li>
        <li>
          <strong>Nghe lồng tiếng và tải về.</strong> Video dài được chia khối ~5 phút: khối đầu
          phát được ngay khi xong, các khối sau tự hoàn tất. Xong hết thì tải MP3 lồng tiếng và phụ
          đề SRT.
        </li>
      </ol>
    </section>
  );
}

const SIDEBAR_VOICES = Object.entries(VOICE_LABELS) as Array<[Voice, string]>;

export default function App() {
  const [job, setJob] = useState<PublicJob | null>(null);
  const [busy, setBusy] = useState<BusyKind>(null);
  const [error, setError] = useState<string | null>(null);
  const [voice, setVoice] = useState<Voice>('female');
  const [rate, setRate] = useState(1);
  const [retrying, setRetrying] = useState<number | null>(null);
  const [loadingSaved, setLoadingSaved] = useState<boolean>(() => Boolean(savedJobId()));

  // Khôi phục tác vụ đang xem nếu tải lại trang (?job=...).
  useEffect(() => {
    const saved = savedJobId();
    if (!saved) return undefined;
    let cancelled = false;
    getJob(saved)
      .then((fresh) => {
        if (cancelled) return;
        setJob(fresh);
        setVoice(fresh.voice);
        setRate(fresh.rate);
      })
      .catch((err) => {
        if (!cancelled) setError(messageOf(err));
      })
      .finally(() => {
        if (!cancelled) setLoadingSaved(false);
      });
    return () => {
      cancelled = true;
    };
  }, []);

  const jobId = job?.id;
  useEffect(() => {
    try {
      const url = new URL(window.location.href);
      if (jobId) url.searchParams.set('job', jobId);
      else url.searchParams.delete('job');
      window.history.replaceState(null, '', url.toString());
    } catch {
      // bỏ qua nếu trình duyệt chặn
    }
  }, [jobId]);

  // Tự hỏi lại trạng thái khi đang phân tích hoặc còn khối chưa xong.
  const polling = shouldPoll(job);
  useEffect(() => {
    if (!jobId || !polling) return undefined;
    let cancelled = false;
    let timer = 0;
    const tick = async () => {
      try {
        const fresh = await getJob(jobId);
        if (cancelled) return;
        setJob((prev) => (prev && prev.id === fresh.id ? fresh : prev));
      } catch (err) {
        if (cancelled) return;
        if (err instanceof ApiError && (err.status === 404 || err.status === 410)) {
          setError(messageOf(err));
          return;
        }
      }
      if (!cancelled) timer = window.setTimeout(tick, 1500);
    };
    timer = window.setTimeout(tick, 1000);
    return () => {
      cancelled = true;
      window.clearTimeout(timer);
    };
  }, [jobId, polling]);

  const startUrl = useCallback(
    async (url: string) => {
      setBusy('url');
      setError(null);
      try {
        const fresh = await createJob({ url, voice, rate });
        setJob(fresh);
      } catch (err) {
        setError(messageOf(err));
      } finally {
        setBusy(null);
      }
    },
    [voice, rate],
  );

  const startUpload = useCallback(
    async (file: File) => {
      setBusy('upload');
      setError(null);
      try {
        const fresh = await uploadJob(file, voice, rate);
        setJob(fresh);
      } catch (err) {
        setError(messageOf(err));
      } finally {
        setBusy(null);
      }
    },
    [voice, rate],
  );

  const applyVoice = useCallback(async () => {
    if (!job) return;
    if (job.voice === voice && job.rate === rate) return;
    setError(null);
    setBusy('apply');
    try {
      const fresh = await changeVoice(job.id, voice, rate);
      setJob(fresh);
    } catch (err) {
      setError(messageOf(err));
    } finally {
      setBusy(null);
    }
  }, [job, voice, rate]);

  const handleRetryChunk = useCallback(
    async (index: number) => {
      if (!job) return;
      setRetrying(index);
      setError(null);
      try {
        const fresh = await retryChunk(job.id, index);
        setJob(fresh);
      } catch (err) {
        setError(messageOf(err));
      } finally {
        setRetrying(null);
      }
    },
    [job],
  );

  const canApply = Boolean(job && (job.voice !== voice || job.rate !== rate));

  return (
    <div className="app-shell">
      <aside className="sidebar">
        <div className="sidebar-brand">
          <BrandMark />
          <div>
            <strong>Lồng tiếng video</strong>
            <span>Nghe tiếng Việt, giữ hình ảnh gốc</span>
          </div>
        </div>

        <nav className="sidebar-nav" aria-label="Điều hướng chính">
          <span className="nav-section">Bảng điều khiển</span>
          <a className="nav-item is-active" href="#composer">
            <span className="nav-icon" aria-hidden="true">
              ▶
            </span>
            Lồng tiếng video
          </a>
          <a className="nav-item" href="#workspace">
            <span className="nav-icon" aria-hidden="true">
              ≡
            </span>
            Đang xử lý
          </a>
          <a className="nav-item" href="#guide">
            <span className="nav-icon" aria-hidden="true">
              ?
            </span>
            Cách hoạt động
          </a>

          <span className="nav-section">Giọng đọc</span>
          <ul className="voice-roster">
            {SIDEBAR_VOICES.map(([id, label], index) => (
              <li key={id}>
                <span className={`voice-dot voice-dot--${index % 4}`} aria-hidden="true" />
                {label}
              </li>
            ))}
          </ul>
        </nav>

        <div className="sidebar-card">
          <span className="sidebar-badge">Miễn phí 100%</span>
          <strong>Không cần API key</strong>
          <p>
            Google Translate + Whisper cục bộ. Giọng Edge-TTS ưu tiên, tự chuyển Google TTS khi bị
            giới hạn.
          </p>
        </div>

        <div className="sidebar-foot">yt-dlp · ffmpeg · Edge-TTS · chạy trên máy chủ của bạn</div>
      </aside>

      <div className="app-main">
        <header className="topbar">
          <div className="topbar-inner">
            <div>
              <div className="page-kicker">{job ? 'Đang xử lý' : 'Bảng điều khiển'}</div>
              <h1 className="page-title">
                {job ? 'Lồng tiếng video của bạn' : 'Dán link, nghe tiếng Việt'}
              </h1>
            </div>
            <div className="topbar-meta">
              <span className="top-pill">
                <span className="status-dot" aria-hidden="true" />
                Sẵn sàng
              </span>
              <span className="top-pill">7 giọng đọc</span>
              <span className="top-pill">Không giới hạn thời lượng</span>
            </div>
          </div>
        </header>

        <main className="container main">
          <div id="composer">
            <SearchBar
              voice={voice}
              rate={rate}
              busy={busy}
              canApply={canApply}
              onVoiceChange={setVoice}
              onRateChange={setRate}
              onSubmitUrl={startUrl}
              onUpload={startUpload}
              onApply={applyVoice}
            />
          </div>

          {error && (
            <div className="alert alert-error" role="alert">
              <span>{error}</span>
              <button
                type="button"
                className="alert-close"
                onClick={() => setError(null)}
                aria-label="Đóng thông báo"
              >
                ×
              </button>
            </div>
          )}

          {!job && !loadingSaved && <Intro />}

          {loadingSaved && !job && (
            <div className="card state-card" aria-live="polite">
              <span className="spinner" aria-hidden="true" />
              <div>
                <strong>Đang tải lại tác vụ đã lưu…</strong>
              </div>
            </div>
          )}

          {job && (
            <section className="job-section" id="workspace">
              <JobHeader job={job} />

              {job.status === 'analyzing' && (
                <div className="card state-card" aria-live="polite">
                  <span className="spinner" aria-hidden="true" />
                  <div>
                    <strong>Đang phân tích video…</strong>
                    <p>{job.analysisMessage || 'Đang kiểm tra phụ đề và chuẩn bị nguồn lời nói.'}</p>
                    {job.title && job.title !== 'Video' && (
                      <p className="state-sub">{job.title}</p>
                    )}
                  </div>
                </div>
              )}

              {job.status === 'error' && (
                <div className="alert alert-error" role="alert">
                  <div>
                    <strong>Không phân tích được video này.</strong>
                    <p>{job.error || 'Hãy thử lại hoặc tải file audio/video lên.'}</p>
                  </div>
                </div>
              )}

              {job.segments.length > 0 && (
                <DubbingView
                  key={job.id}
                  job={job}
                  onRetryChunk={handleRetryChunk}
                  retryingIndex={retrying}
                />
              )}
            </section>
          )}
        </main>

        <footer className="app-footer">
          <div className="container">
            API key (nếu có) chỉ nằm ở server. Không có key vẫn chạy được: dịch bằng Google
            Translate miễn phí và nhận dạng lời nói bằng Whisper cục bộ. Giọng đọc dùng Edge-TTS,
            tự chuyển Google TTS khi cần.
          </div>
        </footer>
      </div>
    </div>
  );
}
