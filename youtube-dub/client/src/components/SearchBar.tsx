import { useState, type FormEvent } from 'react';
import type { Voice } from '../types';
import { VOICE_LABELS } from '../utils';

export type BusyKind = 'url' | 'upload' | 'apply' | null;

interface Props {
  voice: Voice;
  rate: number;
  busy: BusyKind;
  canApply: boolean;
  onVoiceChange: (voice: Voice) => void;
  onRateChange: (rate: number) => void;
  onSubmitUrl: (url: string) => void;
  onUpload: (file: File) => void;
  onApply: () => void;
}

const RATES = [0.7, 0.8, 0.9, 1, 1.1, 1.2, 1.3, 1.4, 1.5];

export default function SearchBar({
  voice,
  rate,
  busy,
  canApply,
  onVoiceChange,
  onRateChange,
  onSubmitUrl,
  onUpload,
  onApply,
}: Props) {
  const [url, setUrl] = useState('');
  const [localError, setLocalError] = useState<string | null>(null);
  const isBusy = busy !== null;

  const submit = (event: FormEvent) => {
    event.preventDefault();
    const value = url.trim();
    if (!value) {
      setLocalError('Hãy dán link video YouTube trước khi bấm Dịch.');
      return;
    }
    setLocalError(null);
    onSubmitUrl(value);
  };

  return (
    <section className="card search-card">
      <form className="url-row" onSubmit={submit}>
        <input
          className="url-input"
          type="text"
          inputMode="url"
          autoComplete="off"
          spellCheck={false}
          placeholder="Dán link YouTube, ví dụ: https://www.youtube.com/watch?v=..."
          value={url}
          disabled={isBusy}
          onChange={(event) => {
            setUrl(event.target.value);
            if (localError) setLocalError(null);
          }}
          aria-label="Link video YouTube"
        />
        <button className="btn btn-primary btn-dub" type="submit" disabled={isBusy}>
          {busy === 'url' ? 'Đang kiểm tra…' : 'Dịch'}
        </button>
      </form>
      {localError && (
        <p className="field-error" role="alert">
          {localError}
        </p>
      )}

      <div className="options-row">
        <div className="field">
          <label htmlFor="voice">Giọng đọc</label>
          <select
            id="voice"
            value={voice}
            disabled={isBusy}
            onChange={(event) => onVoiceChange(event.target.value as Voice)}
          >
            {(Object.keys(VOICE_LABELS) as Voice[]).map((key) => (
              <option key={key} value={key}>
                {VOICE_LABELS[key]}
              </option>
            ))}
          </select>
        </div>
        <div className="field">
          <label htmlFor="rate">Tốc độ đọc</label>
          <select
            id="rate"
            value={rate}
            disabled={isBusy}
            onChange={(event) => onRateChange(Number(event.target.value))}
          >
            {RATES.map((value) => (
              <option key={value} value={value}>
                {value.toFixed(1)}x{value === 1 ? ' (mặc định)' : ''}
              </option>
            ))}
          </select>
        </div>
        <div className="field field--upload">
          <span className="field-label">Link bị lỗi hoặc video riêng tư?</span>
          <label className={`btn btn-ghost upload-btn${isBusy ? ' is-disabled' : ''}`}>
            {busy === 'upload' ? 'Đang tải file lên…' : 'Tải file audio/video lên'}
            <input
              type="file"
              accept="audio/*,video/*,.mp3,.wav,.m4a,.aac,.ogg,.opus,.flac,.mp4,.m4v,.mkv,.webm,.mov,.avi"
              disabled={isBusy}
              onChange={(event) => {
                const file = event.target.files?.[0];
                if (file) onUpload(file);
                event.target.value = '';
              }}
            />
          </label>
        </div>
        {canApply && (
          <div className="field field--apply">
            <span className="field-label">Đổi giọng cho video hiện tại</span>
            <button
              type="button"
              className="btn btn-ghost"
              disabled={isBusy}
              onClick={onApply}
            >
              {busy === 'apply' ? 'Đang tạo job mới…' : 'Áp dụng giọng mới'}
            </button>
          </div>
        )}
      </div>
      <p className="search-hint">
        Video dài được xử lý theo từng khối ~5 phút: khối đầu phát được ngay khi xong, các khối
        sau tự hoàn tất. Đổi giọng/tốc độ sẽ dùng lại phần nhận dạng và bản dịch đã có.
      </p>
    </section>
  );
}
