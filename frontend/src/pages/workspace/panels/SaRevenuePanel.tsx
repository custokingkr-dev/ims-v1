import { useEffect, useState } from 'react';
import { billingClient } from '../../../services/billingApi';
import { catalogClient } from '../../../services/catalogApi';
import type { OrderInvoiceListItem, OrderInvoiceStats } from '../../../generated/catalogClient';
import { useAuth } from '../../../contexts/AuthContext';
import { ModuleShell, PanelMessage, Stat } from '../ui';
import { formatMoney } from '../utils';
import { Alert } from '../../../shared/components/Alert';
import { mergedRupees } from './invoiceMoney';
import { ORDER_INVOICE_LIMIT, attempt, countSub, orderInvoiceRows, orderInvoiceStats, partialSub, reasonOf } from './invoiceLedgers';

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
  const { user } = useAuth();
  // Only Operator Superadmin may read order invoices; anyone else is denied the routes, so they are never asked and
  // the billing figures stand alone without a standing "partial" notice.
  const readsOrderLedger = user?.role === 'OPERATOR_SUPERADMIN';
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
      readsOrderLedger ? attempt(() => catalogClient.getOrderInvoiceStats()) : Promise.resolve(null),
      readsOrderLedger ? attempt(() => catalogClient.listOrderInvoices({ limit: ORDER_INVOICE_LIMIT })) : Promise.resolve([]),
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
  // Nothing to show: billing failed and the order ledger failed too, or is not this user's to read.
  const nothingLoaded = manualFailed && (!readsOrderLedger || orderFailed);
  const orderPaid = orderRows.filter((r) => r.paymentStatus === 'PAID').length;
  const orderAwaiting = orderRows.length - orderPaid;
  const retry = <button className="ck-btn ck-btn-ghost" onClick={() => void load()}>Retry</button>;
  const partialReason = [manualFailed && `Manual invoices: ${error}`, (orderFailed || orderCountsFailed) && `Order invoices: ${orderError || orderListError}`]
    .filter(Boolean).join(' ');

  return (
    <ModuleShell title="Invoice analytics" subtitle="Platform invoice counts and billed value. GMV does not measure revenue, cash collected, or profit.">
      {loading ? (
        <div className="ck-card"><PanelMessage>Loading invoice statistics…</PanelMessage></div>
      ) : nothingLoaded ? (
        <div className="ck-card">
          <Alert tone="danger" action={retry}>{!readsOrderLedger || error === orderError ? error : partialReason}</Alert>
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
              sub={countSub(manualFailed, orderCountsFailed, orderRows.length, orderStats?.count, 'Settled invoices · all time')}
              tone="green"
            />
            <Stat
              label="Pending"
              value={Number(stats?.pending ?? 0) + orderAwaiting}
              sub={countSub(manualFailed, orderCountsFailed, orderRows.length, orderStats?.count, 'Awaiting payment · all time')}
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
