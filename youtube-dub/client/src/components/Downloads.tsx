import { fullAudioUrl, srtUrl } from '../api';
import type { PublicJob } from '../types';
import { VOICE_LABELS } from '../utils';

interface Props {
  job: PublicJob;
}

export default function Downloads({ job }: Props) {
  const done = job.status === 'done';
  return (
    <section className="card download-card">
      <div className="card-head">
        <div>
          <h2>Tải về</h2>
          <p className="card-sub">
            {done
              ? 'Toàn bộ video đã lồng tiếng xong. File MP3 có thể mất vài giây để ghép lần đầu.'
              : 'Khả dụng khi tất cả các khối xử lý xong.'}
          </p>
        </div>
      </div>
      <div className="download-actions">
        {done ? (
          <a className="btn btn-primary" href={fullAudioUrl(job.id)} download>
            Tải MP3 lồng tiếng
          </a>
        ) : (
          <button type="button" className="btn btn-primary" disabled>
            Tải MP3 lồng tiếng
          </button>
        )}
        {done ? (
          <a className="btn btn-ghost" href={srtUrl(job.id)} download>
            Tải phụ đề SRT
          </a>
        ) : (
          <button type="button" className="btn btn-ghost" disabled>
            Tải phụ đề SRT
          </button>
        )}
      </div>
      <p className="download-meta">
        {job.progress.done}/{job.progress.total} khối đã xong · Giọng{' '}
        {VOICE_LABELS[job.voice] ?? job.voice} · Tốc độ đọc{' '}
        {job.rate.toFixed(1)}x
      </p>
    </section>
  );
}
