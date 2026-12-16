import type { PublicJob } from '../types';
import { chunkStatusLabel, formatTime } from '../utils';

interface Props {
  job: PublicJob;
  activeIndex: number;
  onSelect: (index: number) => void;
  onRetry: (index: number) => void;
  retryingIndex: number | null;
}

export default function ChunkList({ job, activeIndex, onSelect, onRetry, retryingIndex }: Props) {
  const chunks = job.chunks;
  const forceHours = job.duration >= 3600;
  return (
    <section className="card chunk-card">
      <div className="card-head">
        <div>
          <h2>Các khối lồng tiếng</h2>
          <p className="card-sub">
            Đã xong {job.progress.done}/{job.progress.total} khối · mỗi khối ~
            {Math.round(job.chunkSeconds / 60)} phút
          </p>
        </div>
      </div>
      <ol className="chunk-list">
        {chunks.map((chunk) => {
          const active = chunk.index === activeIndex;
          const retrying = retryingIndex === chunk.index;
          return (
            <li
              key={chunk.index}
              className={`chunk-row${active ? ' is-active' : ''} chunk-row--${chunk.status}`}
            >
              <button
                type="button"
                className="chunk-main"
                onClick={() => onSelect(chunk.index)}
                title="Tua tới đầu khối này"
              >
                <span className="chunk-index">Khối {chunk.index + 1}</span>
                <span className="chunk-range">
                  {formatTime(chunk.start, forceHours)} – {formatTime(chunk.end, forceHours)}
                </span>
                <span className={`status-pill status-${chunk.status}`}>
                  {chunkStatusLabel(chunk.status)}
                </span>
              </button>
              {active && chunk.status !== 'done' && (
                <span className="chunk-note">
                  {chunk.status === 'pending'
                    ? 'Đang được ưu tiên xử lý…'
                    : chunk.status === 'processing'
                      ? 'Đang tạo giọng đọc cho khối này…'
                      : 'Khối này gặp lỗi.'}
                </span>
              )}
              {chunk.status === 'error' && (
                <div className="chunk-error">
                  <span>{chunk.error || 'Xử lý khối thất bại.'}</span>
                  <button
                    type="button"
                    className="btn btn-small"
                    disabled={retryingIndex !== null}
                    onClick={() => onRetry(chunk.index)}
                  >
                    {retrying ? 'Đang thử lại…' : 'Thử lại'}
                  </button>
                </div>
              )}
            </li>
          );
        })}
      </ol>
    </section>
  );
}
