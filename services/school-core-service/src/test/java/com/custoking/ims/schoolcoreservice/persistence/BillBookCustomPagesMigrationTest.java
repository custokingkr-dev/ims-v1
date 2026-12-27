package com.custoking.ims.schoolcoreservice.persistence;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

class BillBookCustomPagesMigrationTest {
    @Test void currentPagesGainCustomWithoutChangingSavedSnapshotsOrExistingChoices() {
        Assumptions.assumeTrue(DockerClientFactory.instance().isDockerAvailable(), "Docker required");
        try (var pg = new PostgreSQLContainer<>("postgres:16")) {
            pg.start();migrate(pg,"tenant_school",null);migrate(pg,"catalog","42");
            var jdbc=JdbcClient.create(new DriverManagerDataSource(pg.getJdbcUrl(),pg.getUsername(),pg.getPassword()));
            jdbc.sql("INSERT INTO catalog.catalog_orders(id,school_id,category,status,subtotal,gst,total_amount,form_version,form_snapshot,order_selections,attributes) VALUES ('old-pages',1,'BILLBOOKS','DRAFT',0,0,0,2,'{\"keep\":\"old frozen definition\"}'::jsonb,'{}'::jsonb,'{}'::jsonb)").update();
            jdbc.sql("INSERT INTO catalog.catalog_order_lines(order_id,school_id,line_no,option_selections,requested_book_count,book_count,requested_page_count,page_count,attributes) VALUES ('old-pages',1,1,'{\"PAGES\":{\"code\":\"P100\",\"label\":\"100\"}}'::jsonb,2,2,1,1,'{\"keep\":7}'::jsonb)").update();
            String before=snapshot(jdbc), choices=fixedChoices(jdbc);
            migrate(pg,"catalog",null);
            assertThat(jdbc.sql("SELECT count(*) FROM catalog.product_options o JOIN catalog.product_option_groups g ON g.id=o.group_id WHERE g.category_code='BILLBOOKS' AND g.code='PAGES' AND o.code='CUSTOM' AND o.active").query(Integer.class).single()).isEqualTo(1);
            assertThat(jdbc.sql("SELECT input_type||'/'||scope||'/'||render||'/'||required::text FROM catalog.product_option_groups WHERE category_code='BILLBOOKS' AND code='PAGES_CUSTOM'").query(String.class).single()).isEqualTo("INTEGER/LINE/FIELD/false");
            assertThat(snapshot(jdbc)).isEqualTo(before);assertThat(fixedChoices(jdbc)).isEqualTo(choices);
            assertThat(jdbc.sql("""
                    SELECT order_details_billing OR quotation_review_required OR invoice_sent_at IS NOT NULL OR invoice_sent_by IS NOT NULL
                    FROM catalog.catalog_orders WHERE id = 'old-pages'
                    """).query(Boolean.class).single()).isFalse();
            migrate(pg,"catalog",null);
            assertThat(snapshot(jdbc)).isEqualTo(before);assertThat(fixedChoices(jdbc)).isEqualTo(choices);
        }
    }
    // Compare the business fields shared by both schema versions; post-upgrade billing defaults are asserted separately.
    private static String snapshot(JdbcClient jdbc) {return jdbc.sql("SELECT jsonb_build_object('order',(SELECT to_jsonb(o)-ARRAY['design_generation','operations_image_uploads','operations_admin_image_uploads','automation_refresh_pending','automation_refresh_at','automation_refresh_next_attempt_at','automation_refresh_attempts','automation_placement_recorded','automation_completion_recorded','order_details_billing','quotation_review_required','invoice_sent_at','invoice_sent_by'] FROM catalog.catalog_orders o WHERE id='old-pages'),'lines',(SELECT jsonb_agg(to_jsonb(l)-'line_key' ORDER BY line_no) FROM catalog.catalog_order_lines l WHERE order_id='old-pages'))::text").query(String.class).single();}
    private static String fixedChoices(JdbcClient jdbc) {return jdbc.sql("SELECT jsonb_agg(to_jsonb(o) ORDER BY o.id)::text FROM catalog.product_options o JOIN catalog.product_option_groups g ON g.id=o.group_id WHERE g.category_code='BILLBOOKS' AND g.code='PAGES' AND o.code<>'CUSTOM'").query(String.class).single();}
    private static void migrate(PostgreSQLContainer<?> pg,String schema,String target) {var c=Flyway.configure().dataSource(pg.getJdbcUrl(),pg.getUsername(),pg.getPassword()).schemas(schema).defaultSchema(schema).locations("classpath:db/migration/"+schema);if(target!=null)c.target(target);c.load().migrate();}
}
