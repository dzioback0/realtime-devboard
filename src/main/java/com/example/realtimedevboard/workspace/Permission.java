package com.example.realtimedevboard.workspace;

/** Ką darbo erdvės narys gali daryti. Kiekviena {@link WorkspaceRole} suteikia fiksuotą šių teisių rinkinį. */
public enum Permission {
    /** Atidaryti darbo erdvės lentas ir gauti pakeitimus realiu laiku. */
    VIEW,
    /** Pridėti, keisti ir trinti lentos elementus. */
    EDIT,
    /** Vykdyti kodo blokus sandbox'e. */
    RUN,
    /** Kurti lentas. */
    MANAGE_BOARDS,
    /** Keisti pačią darbo erdvę: planą, svečių nustatymus, kvietimo kodą, prisijungimo užklausas. */
    MANAGE_WORKSPACE
}
