'use strict';

const META_REPORT_PATH = '/api/v1/notifications/provider-reports/meta/whatsapp';
const META_REPORT_MAX_BYTES = 2 * 1024 * 1024;
const META_VERIFY_HEADER = 'x-meta-webhook-verify-token';
function isCanonicalMetaReport(pathname, method, rawPath = pathname) {
  return pathname === META_REPORT_PATH && rawPath === META_REPORT_PATH && ['GET', 'POST'].includes(String(method || 'GET').toUpperCase());
}
module.exports = { META_REPORT_PATH, META_REPORT_MAX_BYTES, META_VERIFY_HEADER, isCanonicalMetaReport };
