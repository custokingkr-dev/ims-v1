package com.custoking.ims.operationsservice.persistence;
import com.custoking.ims.operationsservice.application.orderworkflow.configuration.WorkflowConfigurationModel.StageOrigin;
import java.sql.*;
import java.util.UUID;

/** Shared aliases emitted by workflow.stage_history; no original record is rewritten. */
final class StageHistory {
    private StageHistory() { }
    static final String COLUMNS="h.origin_revision_id,h.origin_stage_key,h.origin_step,h.origin_title,(h.current_step IS NULL AND h.origin_step IS NOT NULL) AS archived_stage";
    static StageOrigin read(ResultSet row)throws SQLException{
        UUID revision=row.getObject("origin_revision_id",UUID.class);String key=row.getString("origin_stage_key");Integer step=row.getObject("origin_step",Integer.class);
        return revision==null||key==null||step==null||step<1?null:new StageOrigin(revision,key,step,row.getString("origin_title"),row.getBoolean("archived_stage"));
    }
}
