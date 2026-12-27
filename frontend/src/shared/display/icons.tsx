import type { ComponentType } from 'react';
import type { LucideProps } from 'lucide-react';
import {
  LayoutDashboard, GraduationCap, IndianRupee, SlidersHorizontal,
  CalendarCheck, Clock, UserPlus, FileUp, Users, Package, ShoppingCart,
  CalendarDays, AlertCircle, Plus, ClipboardCheck, Truck,
  ClipboardList, FilePlus, Receipt, Building2, BarChart2,
  TrendingUp, Globe, Package2, School, Images, FileDown, Workflow, Settings2, Send,
  BellRing, Tags, KeyRound,
} from 'lucide-react';

const PANEL_ICONS: Record<string, ComponentType<LucideProps>> = {
  home:            LayoutDashboard,
  students:        GraduationCap,
  fees:            IndianRupee,
  feestructure:    SlidersHorizontal,
  attendance:      CalendarCheck,
  timetable:       Clock,
  addstudent:      UserPlus,
  bulkimport:      FileUp,
  photoimport:     Images,
  studentexport:   FileDown,
  staff:           Users,
  catalog:         Package,
  orders:          ShoppingCart,
  planning:        CalendarDays,
  'ff-dashboard':  AlertCircle,
  'ff-new':        Plus,
  'ff-approvals':  ClipboardCheck,
  'ff-orders':     Truck,
  'sa-all-orders': ClipboardList,
  'nb-work':       Workflow,
  'telegram':      Send,
  // These three had no entry and no fallback glyph, so their nav rows rendered with an
  // empty icon slot and labels out of line with every other row.
  'whatsapp-alerts':   BellRing,
  'vendor-categories': Tags,
  'staff-logins':      KeyRound,
  'sa-nb-admin':   Settings2,
  'sa-new-order':  FilePlus,
  'sa-invoices':   Receipt,
  'sa-schools':    Building2,
  'sa-erp':        BarChart2,
  'sa-revenue':    TrendingUp,
  'sa-catalog':    Package2,
  'za-overview':   Globe,
  'za-schools':    Building2,
  classsetup:      School,
};

interface NavIconProps {
  panelKey: string;
  fallback?: string;
  size?: number;
  strokeWidth?: number;
}

export function NavIcon({ panelKey, fallback, size = 15, strokeWidth = 1.8 }: NavIconProps) {
  const Icon = PANEL_ICONS[panelKey];
  if (!Icon) return fallback ? <span aria-hidden>{fallback}</span> : null;
  return <Icon size={size} strokeWidth={strokeWidth} aria-hidden />;
}
