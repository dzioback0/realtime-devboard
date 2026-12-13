package com.example.realtimedevboard.board;

import com.example.realtimedevboard.workspace.Workspace;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import org.hibernate.annotations.ColumnDefault;

@Entity
public class Board {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    private Workspace workspace;

    @Column(nullable = false)
    private String name;

    /** Svečiai mato tik šias darbo erdvės lentas; nauja lenta nuo jų paslėpta (mažiausių teisių principas). */
    @Column(nullable = false)
    @ColumnDefault("false")
    private boolean guestVisible;

    protected Board() {
    }

    public Board(Workspace workspace, String name) {
        this.workspace = workspace;
        this.name = name;
    }

    public Long getId() {
        return id;
    }

    public Workspace getWorkspace() {
        return workspace;
    }

    public String getName() {
        return name;
    }

    public boolean isGuestVisible() {
        return guestVisible;
    }

    public void showToGuests(boolean visible) {
        this.guestVisible = visible;
    }
}
