package ute.fit.financemanagement.dto.response;

/**
 * kind: APPROVAL_REQUEST | THRESHOLD_WARNING | SYNC_SUCCESS.
 * `id` của APPROVAL_REQUEST chính là transactionId để Mobile gọi approve/reject.
 */
public record NotificationResponse(Long id, String kind, String title, String message,
                                   String timeLabel, boolean actionable,
                                   Long familyId, Long transactionId, boolean read) {
    public NotificationResponse(Long id, String kind, String title, String message,
                                String timeLabel, boolean actionable, Long familyId, Long transactionId) {
        this(id, kind, title, message, timeLabel, actionable, familyId, transactionId, false);
    }
}
