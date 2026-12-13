package com.example.realtimedevboard.workspace;

public enum JoinRequestStatus {
    /** Waiting for an owner of the workspace. */
    PENDING,
    APPROVED,
    DECLINED,
    /** The guest gave up. */
    CANCELLED,
    /** Nobody answered in time; never stored, computed from createdAt. */
    EXPIRED,
    /** Approved and the guest's session was created; a request can be claimed once only. */
    CLAIMED
}
