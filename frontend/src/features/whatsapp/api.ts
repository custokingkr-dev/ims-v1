import api from '../../services/api';
import { createStaffWhatsappContactClient } from '../../generated/staffWhatsappContactClient';
import { createOrderWhatsappClient } from '../../generated/orderWhatsappClient';
import { createOperationalWhatsappSettingsClient } from '../../generated/operationalWhatsappSettingsClient';
export { httpStatus, workflowError } from '../orders/shared/errors';
export const staffWhatsapp = createStaffWhatsappContactClient(api);
export const orderWhatsapp = createOrderWhatsappClient(api);
export const whatsappSettings = createOperationalWhatsappSettingsClient(api);
export const readable = (code: string) => code.toLowerCase().replace(/_/g, ' ').replace(/^./, c => c.toUpperCase());
