package az.freight.security;

/**
 * Üç ayrı istifadəçi dünyası: hər birinin öz cədvəli, öz sessiyası və öz token başlığı var. Bir realmın tokeni
 * digərində heç vaxt keçərli deyil (müştəri tokeni ilə dispetçer API-sinə girmək mümkün deyil).
 */
public enum Realm {
    STAFF(AuthAttributes.STAFF_HEADER),
    CUSTOMER(AuthAttributes.CUSTOMER_HEADER),
    DRIVER(AuthAttributes.DRIVER_HEADER);

    private final String header;

    Realm(String header) {
        this.header = header;
    }

    public String header() {
        return header;
    }
}
