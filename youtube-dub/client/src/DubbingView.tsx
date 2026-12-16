import type { CSSProperties } from 'react';
import { sourceMediaUrl } from './api';
import ChunkList from './components/ChunkList';
import Downloads from './components/Downloads';
import Transcript from './components/Transcript';
import type { PublicJob } from './types';
import { useDubPlayer } from './useDubPlayer';
import { clamp, formatRate, formatTime } from './utils';

interface Props {
  job: PublicJob;
  onRetryChunk: (index: number) => void;
  retryingIndex: number | null;
}

const PLAYBACK_RATES = [0.75, 1, 1.25, 1.5];

function PlayIcon() {
  return (
    <svg viewBox="0 0 24 24" width="22" height="22" aria-hidden="true">
      <path fill="currentColor" d="M8 5.14v13.72c0 .8.87 1.3 1.56.9l11-6.86a1.05 1.05 0 0 0 0-1.8l-11-6.86A1.05 1.05 0 0 0 8 5.14Z" />
    </svg>
  );
}

function PauseIcon() {
  return (
    <svg viewBox="0 0 24 24" width="22" height="22" aria-hidden="true">
      <path fill="currentColor" d="M7 5h3.5v14H7zM13.5 5H17v14h-3.5z" />
    </svg>
  );
}

export default function DubbingView({ job, onRetryChunk, retryingIndex }: Props) {
  const player = useDubPlayer(job);
  const {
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
  } = player;

  const ytFallback = iosFallback && !job.isUpload;
  const forceHours = job.duration >= 3600;
  const shownTime = scrubbing ?? Math.min(time, job.duration);
  const pct = job.duration > 0 ? clamp((shownTime / job.duration) * 100, 0, 100) : 0;

  let dubNote = '';
  if (activeChunk) {
    if (activeChunk.status === 'done') {
      dubNote = `Khối ${activeIndex + 1}: đang phát bản lồng tiếng tiếng Việt.`;
    } else if (activeChunk.status === 'processing') {
      dubNote = `Khối ${activeIndex + 1} đang được lồng tiếng… Tạm thời bạn nghe âm gốc.`;
    } else if (activeChunk.status === 'pending') {
      dubNote = `Khối ${activeIndex + 1} chưa xử lý xong và đã được ưu tiên. Tạm thời bạn nghe âm gốc.`;
    } else {
      dubNote = `Khối ${activeIndex + 1} bị lỗi. Hãy bấm "Thử lại" trong danh sách khối.`;
    }
  }

  return (
    <div className="workspace">
      <div className="col-main">
        <section className="card player-card">
          <div className="stage">
            {job.isUpload ? (
              job.uploadKind === 'video' ? (
                <video
                  key={job.id}
                  ref={player.setNativeElement}
                  className="native-media"
                  src={sourceMediaUrl(job.id)}
                  playsInline
                  preload="metadata"
                  onClick={togglePlay}
                  onLoadedMetadata={handleNativeLoaded}
                  onError={handleNativeError}
                />
              ) : (
                <div className="audio-only">
                  <span className="audio-only-icon" aria-hidden="true">
                    ♪
                  </span>
                  <span className="audio-only-title">{job.title}</span>
                  <span className="audio-only-sub">File âm thanh đã tải lên</span>
                </div>
              )
            ) : (
              <div className="yt-container" ref={player.containerRef} />
            )}
            {!job.isUpload && playerError && (
              <div className="stage-error">
                <p>{playerError}</p>
                <button type="button" className="btn btn-small" onClick={retryYouTube}>
                  Thử tải lại trình phát
                </button>
              </div>
            )}
          </div>

          {job.isUpload && job.uploadKind !== 'video' && (
            <audio
              key={job.id}
              ref={player.setNativeElement}
              className="hidden-media"
              src={sourceMediaUrl(job.id)}
              preload="metadata"
              onLoadedMetadata={handleNativeLoaded}
              onError={handleNativeError}
            />
          )}

          {job.isUpload && playerError && (
            <p className="player-alert" role="alert">
              {playerError}
            </p>
          )}

          <div className="player-controls">
            {!ytFallback && (
              <div className="seek-row">
                <span className="time-label">{formatTime(shownTime, forceHours)}</span>
                <input
                  className="seek-bar"
                  type="range"
                  min={0}
                  max={Math.max(0.1, job.duration)}
                  step={0.1}
                  value={clamp(shownTime, 0, Math.max(0.1, job.duration))}
                  disabled={!ready || !job.duration}
                  style={{ '--pct': `${pct}%` } as CSSProperties}
                  onChange={(event) => scrubTo(Number(event.target.value))}
                  onPointerUp={commitScrub}
                  onTouchEnd={commitScrub}
                  onKeyUp={commitScrub}
                  onBlur={commitScrub}
                  aria-label="Tua video"
                />
                <span className="time-label">{formatTime(job.duration, forceHours)}</span>
              </div>
            )}

            <div className="controls-row">
              {!ytFallback && (
                <button
                  type="button"
                  className="play-btn"
                  onClick={togglePlay}
                  disabled={!ready}
                  aria-label={playing ? 'Tạm dừng' : 'Phát'}
                  title={playing ? 'Tạm dừng' : 'Phát'}
                >
                  {playing ? <PauseIcon /> : <PlayIcon />}
                </button>
              )}

              {!ytFallback && (
                <label className="control-field">
                  <span>Tốc độ phát</span>
                  <select
                    value={playbackRate}
                    disabled={!ready}
                    onChange={(event) => setPlaybackRate(Number(event.target.value))}
                  >
                    {PLAYBACK_RATES.map((value) => (
                      <option key={value} value={value}>
                        {formatRate(value)}
                      </option>
                    ))}
                  </select>
                </label>
              )}

              <label className={`control-field volume-field${ytFallback ? ' is-disabled' : ''}`}>
                <span>Âm gốc của video: {volume}%</span>
                <input
                  type="range"
                  min={0}
                  max={100}
                  step={1}
                  value={volume}
                  disabled={ytFallback}
                  onChange={(event) => setVolume(Number(event.target.value))}
                  aria-label="Âm lượng video gốc"
                />
              </label>

              {!job.isUpload && (
                <label className="control-check">
                  <input
                    type="checkbox"
                    checked={iosFallback}
                    onChange={(event) => setIosFallback(event.target.checked)}
                  />
                  <span>Chế độ iOS (dùng điều khiển gốc của YouTube)</span>
                </label>
              )}
            </div>

            {ytFallback && (
              <p className="control-note">
                Đang ở chế độ iOS: hãy phát/tua bằng nút trên video YouTube, tiếng lồng sẽ tự đồng
                bộ. Âm lượng video gốc chỉnh bằng nút âm lượng của máy.
              </p>
            )}

            {activeChunk && (
              <div className={`dub-status dub-status--${activeChunk.status}`} aria-live="polite">
                {dubNote}
              </div>
            )}
          </div>

          <audio ref={player.dubRef} preload="auto" />
          <audio ref={player.nextRef} preload="auto" />
        </section>

        <Transcript segments={job.segments} time={time} onSeek={(start) => seekTo(start)} />
      </div>

      <aside className="col-side">
        <ChunkList
          job={job}
          activeIndex={activeIndex}
          onSelect={(index) => {
            const chunk = job.chunks[index];
            if (chunk) seekTo(chunk.start);
          }}
          onRetry={onRetryChunk}
          retryingIndex={retryingIndex}
        />
        <Downloads job={job} />
      </aside>
    </div>
  );
}
