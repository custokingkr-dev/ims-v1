package com.custoking.ims.schoolcoreservice.persistence;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.time.OffsetDateTime;
import java.util.*;

/** The catalogue half of the shared database placement/publication ordering protocol. Own-schema reads only. */
public final class CatalogWorkflowPlacementProtocol {
    private final JdbcClient jdbc;
    public CatalogWorkflowPlacementProtocol(JdbcClient jdbc){this.jdbc=jdbc;}
    public record Capability(int protocolVersion,String databaseIdentity,String categoryCode,String workflowDefinition,String orderCode) { }
    public Capability capability(String category){
        if(category==null||!category.matches("[A-Z][A-Z0-9_]{1,59}"))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid category");
        var rows=jdbc.sql("SELECT workflow_definition,order_code FROM catalog.product_categories WHERE code=:category").param("category",category).query().listOfRows();
        if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Category not found");var row=rows.getFirst();
        String database=jdbc.sql("SELECT current_database()||'|'||coalesce(inet_server_addr()::text,'local')||'|'||coalesce(inet_server_port()::text,'local')").query(String.class).single();
        boolean ready=jdbc.sql("SELECT EXISTS(SELECT 1 FROM pg_trigger WHERE tgrelid='catalog.catalog_orders'::regclass AND tgname='require_workflow_placement_protocol' AND tgenabled IN ('O','A'))").query(Boolean.class).single();
        return new Capability(ready?1:0,hash(database),category,(String)row.get("workflow_definition"),(String)row.get("order_code"));
    }
    public OffsetDateTime placementTime(String definition,String category,boolean customised){
        String variant="NOTEBOOK_ORDER_TRACKER".equals(definition)?customised?"CUSTOMISED":"NON_CUSTOMISED":"STANDARD";
        String key="workflow-configuration|"+definition+"|"+category+"|"+variant;
        jdbc.sql("SELECT pg_advisory_xact_lock_shared(hashtextextended(:key,0))").param("key",key).query((r,n)->0).single();
        jdbc.sql("SET LOCAL app.workflow_placement_protocol='v1'").update();
        return jdbc.sql("SELECT clock_timestamp()").query(OffsetDateTime.class).single();
    }
    private static String hash(String value){try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
}
