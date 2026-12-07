package az.freight.notification;

/** Bildiriş kimə: STAFF = bütün dispetçerlər (ortaq lent), CUSTOMER/DRIVER = konkret şəxs. */
public enum RecipientType {
    STAFF("staff_user"), CUSTOMER("customer"), DRIVER("driver");

    /** "Son görülən" id-nin saxlandığı cədvəl. */
    final String table;

    RecipientType(String table) {
        this.table = table;
    }
}
