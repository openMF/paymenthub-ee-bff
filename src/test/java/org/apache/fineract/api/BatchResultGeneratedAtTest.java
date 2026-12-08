package org.apache.fineract.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Date;
import org.apache.fineract.operations.Batch;
import org.junit.jupiter.api.Test;

/** PHEE-492: the batch summary says when the result file was written, for the GovStack status push. */
class BatchResultGeneratedAtTest {

    @Test
    void anIso8601InstantWhenTheBatchHasOne() {
        Batch batch = new Batch();
        batch.setResultGeneratedAt(new Date(Instant.parse("2026-12-08T21:42:27Z").toEpochMilli()));
        assertEquals("2026-12-08T21:42:27Z", BatchApi.resultGeneratedAt(batch));
    }

    @Test
    void aTimestampFromTheDatabaseToo() {
        Batch batch = new Batch();
        batch.setResultGeneratedAt(Timestamp.from(Instant.parse("2026-12-08T21:42:27.120Z")));
        assertEquals("2026-12-08T21:42:27.120Z", BatchApi.resultGeneratedAt(batch));
    }

    @Test
    void nullWhenThereIsNone() {
        assertNull(BatchApi.resultGeneratedAt(new Batch()));
    }
}
