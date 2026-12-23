package com.custoking.ims.operationsservice.infrastructure;

import com.google.cloud.NoCredentials;
import com.google.cloud.storage.BucketInfo;
import com.google.cloud.storage.StorageException;
import com.google.cloud.storage.StorageOptions;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class QuotationDocumentGcsIntegrationTest {
    @Container
    static final GenericContainer<?> GCS = new GenericContainer<>("gcr.io/cloud-devrel-public-resources/storage-testbench:v0.67.0")
            .withExposedPorts(9000).waitingFor(Wait.forHttp("/"));

    @Test
    void privateQuotationRoundTripsWithoutOverwritingAnExistingObject() throws Exception {
        String endpoint = "http://" + GCS.getHost() + ":" + GCS.getMappedPort(9000);
        try (var client = StorageOptions.http().setHost(endpoint).setProjectId("test-project")
                .setCredentials(NoCredentials.getInstance()).build().getService()) {
            String bucket = "test-quotations";
            var privacy = BucketInfo.IamConfiguration.newBuilder().setIsUniformBucketLevelAccessEnabled(true)
                    .setPublicAccessPrevention(BucketInfo.PublicAccessPrevention.ENFORCED).build();
            client.create(BucketInfo.newBuilder(bucket).setIamConfiguration(privacy).build());
            var storage = new QuotationDocumentStorage(bucket, client);
            byte[] bytes = QuotationDocumentStorageTest.png();
            var document = storage.validate(bytes, "quote.png", "image/png");
            String key = "schools/7/firefighting/quotations/" + UUID.randomUUID() + document.extension();

            var unprotected = client.create(BucketInfo.of("test-quotations-no-privacy-settings"));
            var unavailableStorage = new QuotationDocumentStorage(unprotected.getName(), client);
            assertThatThrownBy(() -> unavailableStorage.write(key, document)).isInstanceOfSatisfying(
                    ResponseStatusException.class, error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
            assertThat(client.get(unprotected.getName(), key)).isNull();

            storage.write(key, document);
            var object = client.get(bucket, key);
            assertThat(object.getContentType()).isEqualTo("image/png");
            assertThat(object.getCacheControl()).isEqualTo("private, no-store");
            assertThatThrownBy(() -> storage.write(key, document)).isInstanceOfSatisfying(ResponseStatusException.class, error -> {
                assertThat(error.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
                assertThat(error.getCause()).isInstanceOfSatisfying(StorageException.class, cause -> assertThat(cause.getCode()).isEqualTo(412));
            });
            assertThat(client.get(bucket, key).getGeneration()).isEqualTo(object.getGeneration());
            assertThat(storage.read(key)).isEqualTo(bytes);

            storage.delete(key);
            storage.delete(key);
            assertThat(client.get(bucket, key)).isNull();
            assertThatThrownBy(() -> storage.read(key)).isInstanceOfSatisfying(
                    ResponseStatusException.class, error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        }
    }
}
