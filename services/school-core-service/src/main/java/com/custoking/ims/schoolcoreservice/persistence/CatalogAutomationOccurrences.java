package com.custoking.ims.schoolcoreservice.persistence;

import com.custoking.ims.schoolcoreservice.outbox.OutboxWriter;
import com.custoking.ims.schoolcoreservice.security.TenantContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Explicit source facts, committed with the owning mutation; reporting snapshots never create occurrences. */
final class CatalogAutomationOccurrences {
    private final JdbcClient jdbc;
    private final OutboxWriter outbox;
    CatalogAutomationOccurrences(JdbcClient jdbc, OutboxWriter outbox) { this.jdbc=jdbc; this.outbox=outbox; }

    void lifecycle(String orderId,String eventType) {
        String marker="ORDER_PLACED".equals(eventType)?"automation_placement_recorded":"automation_completion_recorded";
        if(jdbc.sql("UPDATE catalog.catalog_orders SET "+marker+"=true WHERE id=:id AND NOT "+marker).param("id",orderId).update()==0)return;
        capture(orderId,eventType,eventType,Map.of());
    }

    void image(String orderId,long assetId,String role,String filename,String subItem,UUID lineKey) {
        role=role==null?null:role.toUpperCase(java.util.Locale.ROOT);
        if (!"OPERATIONS".equals(role) && !"OPERATOR_SUPERADMIN".equals(role)) return;
        var counts=jdbc.sql("""
            UPDATE catalog.catalog_orders SET operations_image_uploads=operations_image_uploads+CASE WHEN :ops THEN 1 ELSE 0 END,
                operations_admin_image_uploads=operations_admin_image_uploads+1 WHERE id=:id
            RETURNING operations_image_uploads,operations_admin_image_uploads
            """).param("id",orderId).param("ops","OPERATIONS".equals(role)).query().singleRow();
        var extra=new LinkedHashMap<String,Object>();
        // Both counters are facts at this occurrence; consumers select the configured actor filter.
        extra.put("uploadNumber",counts.get("operations_image_uploads"));
        extra.put("uploadNumberWithAdmins",counts.get("operations_admin_image_uploads"));
        extra.put("filename",filename); extra.put("subItem",subItem);
        if(lineKey!=null) {
            // Retained originals are the ledger: draft edits reinsert line rows, so a counter there would be lost. The order row is locked.
            var line=jdbc.sql("""
                SELECT count(*) FILTER (WHERE upper(uploaded_role)='OPERATIONS') AS operations,count(*) AS with_admins
                FROM catalog.catalog_order_assets WHERE order_id=:id AND line_key=:line
                    AND asset_kind IN ('DESIGN','DESIGN_DRAFT','PRINT_REFERENCE') AND content_type IN ('image/png','image/jpeg','image/webp')
                    AND upper(uploaded_role) IN ('OPERATIONS','OPERATOR_SUPERADMIN')
                """).param("id",orderId).param("line",lineKey).query().singleRow();
            extra.put("subItemUploadNumber",line.get("operations"));
            extra.put("subItemUploadNumberWithAdmins",line.get("with_admins"));
        }
        capture(orderId,"OPERATIONS_IMAGE_UPLOADED","UPLOAD:"+assetId,extra);
    }

    private void capture(String id,String type,String key,Map<String,Object> extra) {
        var rows=jdbc.sql("""
            SELECT o.school_id,o.category,o.order_number,o.version,s.name AS school_name,s.time_zone,c.label,
                clock_timestamp() AS occurred_at FROM catalog.catalog_orders o
            LEFT JOIN tenant_school.schools s ON s.id=o.school_id
            LEFT JOIN catalog.product_categories c ON c.code=o.category WHERE o.id=:id
            """).param("id",id).query().listOfRows();
        if(rows.isEmpty() || rows.getFirst().get("school_id")==null)return;
        var row=rows.getFirst(); var eventId=UUID.randomUUID();
        var payload=new LinkedHashMap<String,Object>();
        payload.put("eventId",eventId.toString());payload.put("eventType",type);payload.put("orderId",id);
        payload.put("schoolId",row.get("school_id"));payload.put("categoryCode",row.get("category"));
        payload.put("orderNumber",row.get("order_number"));payload.put("schoolName",row.get("school_name"));
        Object occurred=row.get("occurred_at");
        String occurredAt=occurred instanceof java.sql.Timestamp timestamp?timestamp.toInstant().toString():occurred.toString();
        payload.put("itemLabel",row.get("label"));payload.put("occurredAt",occurredAt);
        payload.put("sourceVersion",row.get("version"));payload.put("actorId",TenantContext.get().userId());
        payload.put("actorRole",TenantContext.get().role()==null?null:TenantContext.get().role().toUpperCase(java.util.Locale.ROOT));payload.put("timeZone",row.get("time_zone"));payload.putAll(extra);
        int inserted=jdbc.sql("""
            INSERT INTO catalog.order_automation_occurrences(event_id,order_id,school_id,occurrence_key,event_type,payload)
            VALUES(:event,:id,:school,:key,:type,CAST(:payload AS jsonb)) ON CONFLICT(order_id,occurrence_key) DO NOTHING
            """).param("event",eventId).param("id",id).param("school",row.get("school_id"))
            .param("key",key).param("type",type).param("payload",Json.write(payload)).update();
        if(inserted==1)outbox.append("order.automation.v1","OrderAutomation:"+eventId,"CatalogOrder",id,
            ((Number)row.get("school_id")).longValue(),payload);
    }
}
