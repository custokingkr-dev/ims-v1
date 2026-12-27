ALTER TABLE workflow.workflow_notebook_trackers
    ADD COLUMN order_details_billing BOOLEAN NOT NULL DEFAULT false;
