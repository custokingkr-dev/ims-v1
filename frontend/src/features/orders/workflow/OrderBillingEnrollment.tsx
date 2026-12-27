import { useState } from 'react';
import { Modal } from '../../../components/Modal';
import api from '../../../services/api';
import { isQuotationCategory } from '../../catalog/quotation/api';
import { workflowError } from '../shared/errors';

export function supportsOrderDetailsBilling(category: string): boolean {
  return isQuotationCategory(category) || ['MEDALS', 'TROPHIES', 'TIES'].includes(category);
}

type Review = { orderId: string; workflowVersion: number; orderVersion: number; quotationStatus: string | null;
  enrolled: boolean; reserved: boolean; releaseAvailable: boolean; blockers: string[] };

export function OrderBillingEnrollment({ orderId, disabled, onEnrolled }: {
  orderId: string; disabled?: boolean; onEnrolled: () => void;
}) {
  const [open, setOpen] = useState(false);
  const [review, setReview] = useState<Review>();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const path = `/workflows/order-details-billing/${encodeURIComponent(orderId)}/enrollment`;

  const load = async () => {
    setOpen(true); setBusy(true); setReview(undefined); setError('');
    try {
      const { data } = await api.get<Review>(path);
      if (data.orderId !== orderId || !Number.isSafeInteger(data.orderVersion) || !Number.isSafeInteger(data.workflowVersion)
        || !Array.isArray(data.blockers)) throw new Error('The billing review is incomplete. Reload it to continue.');
      setReview(data);
    } catch (e) {
      setError(workflowError(e, 'The billing review could not be loaded.'));
    } finally {
      setBusy(false);
    }
  };

  const enroll = async (release = false) => {
    if (!review || busy || (release ? !review.releaseAvailable : review.blockers.length > 0)) return;
    setBusy(true); setError('');
    try {
      const { data } = await api.post<Review>(path, { workflowVersion: review.workflowVersion, orderVersion: review.orderVersion, release });
      if (data.orderId !== orderId || (release ? data.reserved : !data.enrolled)) throw new Error('Enrolment is unconfirmed. Reload the review.');
      setOpen(false);
      onEnrolled();
    } catch (e) {
      setReview(undefined);
      setError(workflowError(e, 'Enrolment is unconfirmed. Reload the review.'));
    } finally {
      setBusy(false);
    }
  };

  return <>
    <button type="button" className="ck-btn ck-btn-ghost" disabled={disabled || busy} onClick={() => void load()}>Review first-stage billing</button>
    {open && <Modal title="Review first-stage billing" onClose={() => setOpen(false)} disabled={busy} footer={<>
      <button type="button" className="ck-btn ck-btn-ghost" disabled={busy} onClick={() => setOpen(false)}>Close</button>
      {!review && !!error && <button type="button" className="ck-btn ck-btn-ghost" onClick={() => void load()}>Reload review</button>}
      {review?.enrolled && <button type="button" className="ck-btn ck-btn-g" onClick={() => { setOpen(false); onEnrolled(); }}>Refresh order</button>}
      {review?.releaseAvailable && <button type="button" className="ck-btn ck-btn-ghost" disabled={busy}
        onClick={() => void enroll(true)}>Release billing hold</button>}
      {review && !review.enrolled && <button type="button" className="ck-btn ck-btn-g" disabled={busy || review.blockers.length > 0}
        onClick={() => void enroll()}>Enroll this order</button>}
    </>}>
      {busy && <p role="status">Checking the saved order and workflow?</p>}
      {error && <p role="alert">{error}</p>}
      {review?.enrolled && <p>First-stage billing is already enabled for this order.</p>}
      {review && !review.enrolled && <>
        <p>Existing Sub Items, artwork and workflow stages will be retained. Order Details will require the school?s confirmation and a recorded invoice share.</p>
        {review.quotationStatus && <p>Current quotation status: {review.quotationStatus.toLowerCase()}.</p>}
        {review.reserved && <p>The workflow is waiting for Catalogue to finish enrolling this order.</p>}
        {review.blockers.length > 0 && <ul>{review.blockers.map(item => <li key={item}>{item}</li>)}</ul>}
      </>}
    </Modal>}
  </>;
}
