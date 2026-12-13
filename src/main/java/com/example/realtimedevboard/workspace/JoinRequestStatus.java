package com.example.realtimedevboard.workspace;

public enum JoinRequestStatus {
    /** Laukia darbo erdvės savininko sprendimo. */
    PENDING,
    APPROVED,
    DECLINED,
    /** Svečias atsisakė. */
    CANCELLED,
    /** Niekas laiku neatsakė; DB nesaugoma, apskaičiuojama iš createdAt. */
    EXPIRED,
    /** Priimta ir svečio sesija sukurta; užklausą atsiimti galima tik kartą. */
    CLAIMED
}
