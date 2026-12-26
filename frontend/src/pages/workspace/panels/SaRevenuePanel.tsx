import { useEffect, useState } from 'react';
import { billingClient } from '../../../services/billingApi';
import { catalogClient } from '../../../services/catalogApi';
import type { OrderInvoiceListItem, OrderInvoiceStats } from '../../../generated/catalogClient';
import { ModuleShell, PanelMessage, Stat } from '../ui';
import { formatMoney } from '../utils';
import { Alert } from '../../../shared/components/Alert';
import { mergedRupees } from './invoiceMoney';
import { attempt, orderInvoiceRows, orderInvoiceStats, partialSub, reasonOf } from './SaInvoicesPanel';

interface InvStats {
  sentThisMonth: number;
  paid: number;
  pending: number;
  totalInvoiced: number; // whole rupees, like every billing invoice amount
  periodStart?: string;
  periodEndExclusive?: string;
  reportingTimeZone?: string;
}

/**
 * Invoice counts and billed value across both ledgers: billing's manual invoices (whole rupees) and
 * school-core's order invoices (paise). Either may fail on its own; the figures then say they are partial.
 */
export function SaRevenuePanel() {
  const [stats, setStats] = useState<InvStats | null>(null);
  const [orderStats, setOrderStats] = useState<OrderInvoiceStats | null>(null);
  const [orderRows, setOrderRows] = useState<OrderInvoiceListItem[]>([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');
  const [orderError, setOrderError] = useState('');
  const [orderListError, setOrderListError] = useState('');

  const load = async () => {
    setLoading(true);
    setError(''); setOrderError(''); setOrderListError('');
    // The canonical billing route; /sa/invoices/stats is a deprecated compatibility alias.
    const [manual, order, list] = await Promise.allSettled([
      attempt(() => billingClient.getInvoiceStatistics()),
      attempt(() => catalogClient.getOrderInvoiceStats()),
      attempt(() => catalogClient.listOrderInvoices()),
    ]);
    setStats(manual.status === 'fulfilled' ? (manual.value as InvStats) ?? null : null);
    setError(reasonOf(manual, 'Failed to load invoice statistics.'));
    setOrderStats(order.status === 'fulfilled' ? orderInvoiceStats(order.value) : null);
    setOrderError(reasonOf(order, 'Failed to load order invoice statistics.'));
    setOrderRows(list.status === 'fulfilled' ? orderInvoiceRows(list.value) : []);
    setOrderListError(reasonOf(list, 'Failed to load order invoices.'));
    setLoading(false);
  };

  useEffect(() => { void load(); }, []);

  const manualFailed = Boolean(error);
  const orderFailed = Boolean(orderError);
  const orderCountsFailed = Boolean(orderListError);
  const orderPaid = orderRows.filter((r) => r.paymentStatus === 'PAID').length;
  const orderAwaiting = orderRows.length - orderPaid;
  const retry = <button className="ck-btn ck-btn-ghost" onClick={() => void load()}>Retry</button>;
  const partialReason = [manualFailed && `Manual invoices: ${error}`, (orderFailed || orderCountsFailed) && `Order invoices: ${orderError || orderListError}`]
    .filter(Boolean).join(' ');

  return (
    <ModuleShell title="Invoice analytics" subtitle="Platform invoice counts and billed value. GMV does not measure revenue, cash collected, or profit.">
      {loading ? (
        <div className="ck-card"><PanelMessage>Loading invoice statistics…</PanelMessage></div>
      ) : manualFailed && orderFailed ? (
        <div className="ck-card">
          <Alert tone="danger" action={retry}>{error === orderError ? error : partialReason}</Alert>
        </div>
      ) : !stats && !orderStats ? (
        <div className="ck-card"><PanelMessage>No invoice data available.</PanelMessage></div>
      ) : (
        <>
          {(manualFailed || orderFailed || orderCountsFailed) && (
            <Alert tone="warning" action={retry}>These totals are partial. {partialReason}</Alert>
          )}
          <div className="ck-grid ck-grid-4">
            <Stat
              label="Issued this month"
              value={Number(stats?.sentThisMonth ?? 0) + Number(orderStats?.issuedThisMonth ?? 0)}
              sub={partialSub(manualFailed, orderFailed, stats?.periodStart
                ? `${new Intl.DateTimeFormat(undefined, { month: 'long', year: 'numeric', timeZone: 'UTC' }).format(new Date(`${stats.periodStart}T00:00:00Z`))} · ${stats.reportingTimeZone || 'UTC'}`
                : 'Invoices issued in the current reporting month')}
              pill="Current"
              tone="blue"
            />
            <Stat
              label="Paid"
              value={Number(stats?.paid ?? 0) + orderPaid}
              sub={partialSub(manualFailed, orderCountsFailed, 'Settled invoices · all time')}
              tone="green"
            />
            <Stat
              label="Pending"
              value={Number(stats?.pending ?? 0) + orderAwaiting}
              sub={partialSub(manualFailed, orderCountsFailed, 'Awaiting payment · all time')}
              pill="Action"
              tone="orange"
            />
            <Stat
              label="Total invoiced (GMV)"
              value={`₹${formatMoney(mergedRupees(Number(stats?.totalInvoiced || 0), Number(orderStats?.totalPaise || 0)))}`}
              sub={partialSub(manualFailed, orderFailed, 'Grand total billed · all time')}
              tone="blue"
            />
          </div>
        </>
      )}
    </ModuleShell>
  );
}
