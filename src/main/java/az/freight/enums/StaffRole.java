package az.freight.enums;

/** Dispetçer tətbiqinin rolları. */
public enum StaffRole {
    /** Hər şey + adminləri idarə edir. */
    SUPER_ADMIN,
    /** Hər şey + dispetçer və redaktorları idarə edir. */
    ADMIN,
    /** Sifariş, maşın, sürücü, müştəri, nasazlıq. */
    DISPATCHER,
    /** Yalnız saytın məzmunu. */
    EDITOR;

    public boolean isAdmin() {
        return this == SUPER_ADMIN || this == ADMIN;
    }

    /** Bu rol hədəf rolu idarə edə (yarada, dəyişə, silə) bilərmi. */
    public boolean canManage(StaffRole target) {
        return this == SUPER_ADMIN || (this == ADMIN && (target == DISPATCHER || target == EDITOR));
    }
}
