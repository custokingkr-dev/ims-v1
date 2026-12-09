package com.custoking.ims.schoolcoreservice.infrastructure;

import com.google.cloud.NoCredentials;
import com.google.cloud.storage.BucketInfo;
import com.google.cloud.storage.StorageOptions;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class CatalogOrderAssetGcsIntegrationTest {
    @Container
    static final GenericContainer<?> GCS = new GenericContainer<>("gcr.io/cloud-devrel-public-resources/storage-testbench:v0.67.0")
            .withExposedPorts(9000).waitingFor(Wait.forHttp("/"));

    @Test
    void privateOrderPhotoRoundTripsAndUncommittedCleanupRemovesIt() throws Exception {
        String endpoint = "http://" + GCS.getHost() + ":" + GCS.getMappedPort(9000);
        try (var client = StorageOptions.http().setHost(endpoint).setProjectId("test-project")
                .setCredentials(NoCredentials.getInstance()).build().getService()) {
            String bucket = "test-catalog-assets";
            client.create(BucketInfo.of(bucket));
            var storage = new CatalogOrderAssetStorage(bucket, "gcs", ".");
            ReflectionTestUtils.setField(storage, "storage", client);
            byte[] bytes = TestImages.png(TestImages.picture(8));
            var photo = storage.validate(bytes, "delivery.png", "PRE_DELIVERY_PHOTO");

            String key = storage.store(7, "TEST-1", photo);
            assertThat(key).startsWith("schools/7/catalog-orders/TEST-1/").endsWith("/delivery.png");
            var object = client.get(bucket, key);
            assertThat(object.getCacheControl()).isEqualTo("private, no-store");
            assertThat(object.getContentType()).isEqualTo("image/png");
            assertThat(storage.read(key)).isEqualTo(bytes);

            storage.deleteUncommitted(key);
            assertThat(client.get(bucket, key)).isNull();
            assertThatThrownBy(() -> storage.read(key)).isInstanceOfSatisfying(
                    ResponseStatusException.class, error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        }
    }
}
