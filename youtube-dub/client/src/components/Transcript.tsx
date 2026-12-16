import { useEffect, useMemo, useRef, useState } from 'react';
import type { Segment } from '../types';
import { formatTime } from '../utils';

interface Props {
  segments: Segment[];
  time: number;
  onSeek: (start: number) => void;
}

export default function Transcript({ segments, time, onSeek }: Props) {
  const [follow, setFollow] = useState(true);
  const listRef = useRef<HTMLDivElement | null>(null);
  const itemRefs = useRef(new Map<number, HTMLButtonElement>());

  const activeId = useMemo(() => {
    let found = -1;
    for (const segment of segments) {
      if (time >= segment.start - 0.05 && time < segment.end + 0.08) {
        found = segment.id;
        break;
      }
      if (segment.start > time + 0.05) break;
    }
    return found;
  }, [segments, time]);

  useEffect(() => {
    if (!follow || activeId < 0) return;
    const container = listRef.current;
    const el = itemRefs.current.get(activeId);
    if (!container || !el) return;
    const top = el.offsetTop;
    const bottom = top + el.offsetHeight;
    const viewTop = container.scrollTop;
    const viewBottom = viewTop + container.clientHeight;
    if (top < viewTop + 10) {
      container.scrollTo({ top: Math.max(0, top - 10), behavior: 'smooth' });
    } else if (bottom > viewBottom - 10) {
      container.scrollTo({ top: bottom - container.clientHeight + 10, behavior: 'smooth' });
    }
  }, [activeId, follow]);

  if (!segments.length) return null;

  return (
    <section className="card transcript-card">
      <div className="card-head">
        <div>
          <h2>Bản dịch theo từng đoạn</h2>
          <p className="card-sub">Bấm vào một đoạn để tua video tới đó.</p>
        </div>
        <label className="toggle-inline">
          <input
            type="checkbox"
            checked={follow}
            onChange={(event) => setFollow(event.target.checked)}
          />
          <span>Tự cuộn theo video</span>
        </label>
      </div>
      <div className="transcript-list" ref={listRef}>
        {segments.map((segment) => {
          const active = segment.id === activeId;
          const hasTranslation = Boolean((segment.translation || '').trim());
          return (
            <button
              key={segment.id}
              type="button"
              ref={(el) => {
                if (el) itemRefs.current.set(segment.id, el);
                else itemRefs.current.delete(segment.id);
              }}
              className={`transcript-item${active ? ' is-active' : ''}`}
              onClick={() => onSeek(segment.start)}
              title="Tua tới đoạn này"
            >
              <span className="transcript-time">
                {formatTime(segment.start)} – {formatTime(segment.end)}
              </span>
              <span className="transcript-body">
                {hasTranslation ? (
                  <>
                    <span className="transcript-vi">{segment.translation}</span>
                    <span className="transcript-orig">{segment.text}</span>
                  </>
                ) : (
                  <>
                    <span className="transcript-orig transcript-orig--single">{segment.text}</span>
                    <span className="transcript-pending">Chưa dịch đoạn này</span>
                  </>
                )}
              </span>
            </button>
          );
        })}
      </div>
    </section>
  );
}
