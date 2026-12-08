package org.apache.fineract.file;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AwsFileTransferPublicUrlTest {

    private static final String STORED = "http://minio:9000/paymenthub-ee/1700000000000_result.csv";

    @Test
    void keepsTheStorageUrlWhenNoPublicHostIsSet() {
        assertThat(AwsFileTransferImpl.publicUrl(STORED, "paymenthub-ee", null)).isEqualTo(STORED);
        assertThat(AwsFileTransferImpl.publicUrl(STORED, "paymenthub-ee", "")).isEqualTo(STORED);
    }

    @Test
    void replacesTheHostWithThePublicHost() {
        assertThat(AwsFileTransferImpl.publicUrl(STORED, "paymenthub-ee", "https://files.example.org"))
                .isEqualTo("https://files.example.org/paymenthub-ee/1700000000000_result.csv");
    }

    @Test
    void leavesUrlsOtherThanMinioAlone() {
        String s3 = "https://paymenthub-ee.s3.ap-south-1.amazonaws.com/result.csv";
        assertThat(AwsFileTransferImpl.publicUrl(s3, "paymenthub-ee", "https://files.example.org")).isEqualTo(s3);
    }
}
