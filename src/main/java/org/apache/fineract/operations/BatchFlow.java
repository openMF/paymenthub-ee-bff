package org.apache.fineract.operations;

/**
 * Whether a batch's own flow failed, from the note the importer writes when the flow ends at an end event whose id
 * contains "Failed": "Failed Batch Request: &lt;end event id&gt;". The importer also writes the bare "Failed Batch
 * Request" when an incident is raised; that note stays after the incident is resolved and the batch completes, so it
 * doesn't count (PHEE-512).
 */
public final class BatchFlow {

    public static final String FAILED_BATCH_NOTE = "Failed Batch Request";

    private BatchFlow() {}

    public static boolean failed(Batch batch) {
        return batch.getNote() != null && batch.getNote().startsWith(FAILED_BATCH_NOTE + ": ");
    }

    /** The status to show: FAILED for a batch whose flow failed, whatever was stored (it's written only on a read). */
    public static String status(Batch batch) {
        return failed(batch) ? BatchStatus.FAILED.name() : String.valueOf(batch.getStatus());
    }
}
