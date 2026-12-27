import { useRef, useState } from 'react';
import api from '../../../services/api';
import { Modal } from '../../../components/Modal';
import { Alert } from '../../../shared/components/Alert';
import type { FirefightingRequest } from '../../../types/workspace';
import { type FfTrackItem, formatFfDate, labelFfStatus } from './ffUtils';

/**
 * The approval timeline of one urgent procurement request. Request pipeline and Approve & fulfill
 * each carried a copy of this fetch and their own drawing of it — one with the shared timeline
 * classes, one in inline styles with a different dot, line and type scale.
 */
export function useFfTimeline() {
  const [request, setRequest] = useState<FirefightingRequest | null>(null);
  const [items, setItems] = useState<FfTrackItem[]>([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(false);
  // Opening a second request before the first answers must not show the first one's timeline.
  const latest = useRef(0);

  const open = async (req: FirefightingRequest) => {
    const ticket = ++latest.current;
    setRequest(req);
    setItems([]);
    setError(false);
    setLoading(true);
    try {
      const res = await api.get<FfTrackItem[]>(`/ff/requests/${req.code}/timeline`);
      if (ticket === latest.current) setItems(Array.isArray(res.data) ? res.data : []);
    } catch {
      if (ticket === latest.current) { setItems([]); setError(true); }
    } finally {
      if (ticket === latest.current) setLoading(false);
    }
  };
  const close = () => { latest.current += 1; setRequest(null); };

  return { request, items, loading, error, open, close };
}

export function FfTimelineModal({ timeline }: { timeline: ReturnType<typeof useFfTimeline> }) {
  const { request, items, loading, error, close } = timeline;
  if (!request) return null;
  return (
    <Modal
      title={request.title}
      subtitle={`${request.code} · ${labelFfStatus(request.status)}`}
      onClose={close}
      footer={<button className="ck-btn ck-btn-ghost" onClick={close}>Close</button>}
    >
      {loading ? (
        <div className="ck-timeline" role="status" aria-label="Loading timeline">
          {[1, 2, 3].map((i) => (
            <div key={i} className="ck-timeline-item">
              <div className="ck-timeline-left">
                <div className="ck-timeline-dot" />
                {i < 3 && <div className="ck-timeline-line" />}
              </div>
              <div className="ck-timeline-body">
                <div className="ck-skeleton ck-skeleton-text ck-w-60" />
                <div className="ck-skeleton ck-skeleton-text ck-w-40" />
              </div>
            </div>
          ))}
        </div>
      ) : error ? (
        <Alert tone="danger">Failed to load timeline. Please close and try again.</Alert>
      ) : items.length === 0 ? (
        <p className="ck-panel-msg">No timeline data available.</p>
      ) : (
        <ol className="ck-timeline">
          {items.map((item, i) => (
            <li key={`${item.status}-${item.at}-${i}`} className="ck-timeline-item">
              <div className="ck-timeline-left">
                <div className="ck-timeline-dot done" />
                {i < items.length - 1 && <div className="ck-timeline-line done" />}
              </div>
              <div className="ck-timeline-body">
                <div className="ck-timeline-title">{labelFfStatus(item.status)}</div>
                <div className="ck-timeline-meta">{formatFfDate(item.at)}</div>
              </div>
            </li>
          ))}
        </ol>
      )}
    </Modal>
  );
}
