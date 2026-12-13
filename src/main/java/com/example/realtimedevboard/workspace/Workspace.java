package com.example.realtimedevboard.workspace;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import org.hibernate.annotations.ColumnDefault;

/**
 * Tenant'as. Prieigą prie visko, kas po juo (lentos, elementai, paleidimai), lemia {@link Membership}:
 * ar esi narys ir su kokia {@link WorkspaceRole}. {@link Plan} nustato darbo erdvės ribas.
 */
@Entity
public class Workspace {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    @ColumnDefault("'FREE'")
    private Plan plan = Plan.FREE;

    /** Savininkas jį dalija, kad svečias galėtų paprašyti prisijungti (žr. JoinRequest). Atsitiktinis, todėl neatspėjamas. */
    @Column(unique = true, length = 16)
    private String inviteCode = Secrets.inviteCode();

    /** Darbo erdvės nustatymas: savininkas gali leisti svečiams vykdyti kodą (pagal darbo erdvės plano ribas). */
    @Column(nullable = false)
    @ColumnDefault("false")
    private boolean guestsMayRun;

    protected Workspace() {
    }

    public Workspace(String name) {
        this(name, Plan.FREE);
    }

    public Workspace(String name, Plan plan) {
        this.name = name;
        this.plan = plan;
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public Plan getPlan() {
        return plan;
    }

    public String getInviteCode() {
        return inviteCode;
    }

    /** Senas kodas iškart nustoja veikti (pvz. jei jis buvo pasidalytas ne su tais žmonėmis). */
    public void regenerateInviteCode() {
        this.inviteCode = Secrets.inviteCode();
    }

    public boolean isGuestsMayRun() {
        return guestsMayRun;
    }

    public void letGuestsRun(boolean allowed) {
        this.guestsMayRun = allowed;
    }

    /** Rolės teisės ir tai, ką prideda šios darbo erdvės nustatymai (šiuo metu: svečiai gali vykdyti kodą). */
    public boolean allows(WorkspaceRole role, Permission permission) {
        return role.allows(permission)
                || (role == WorkspaceRole.GUEST && permission == Permission.RUN && guestsMayRun);
    }

    /** Demo plano jungiklis: mokėjimų integracijos nėra, savininkas tiesiog pasirenka planą. */
    public void changePlan(Plan plan) {
        this.plan = plan;
    }
}
