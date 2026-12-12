package com.example.realtimedevboard.workspace;

/** What a workspace member may do. Each {@link WorkspaceRole} grants a fixed set of these. */
public enum Permission {
    /** Open the workspace's boards and receive live updates. */
    VIEW,
    /** Add, change and delete board elements. */
    EDIT,
    /** Run code blocks in the sandbox. */
    RUN,
    /** Create boards. */
    MANAGE_BOARDS,
    /** Change the workspace itself (plan, settings, members). */
    MANAGE_WORKSPACE
}
