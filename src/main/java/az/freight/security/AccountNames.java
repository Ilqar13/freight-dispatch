package az.freight.security;

import az.freight.entity.Customer;
import az.freight.entity.Driver;
import az.freight.entity.StaffUser;

/** Loglar və tarixçə üçün hesabın oxunaqlı adı (parol/token heç vaxt). */
final class AccountNames {

    private AccountNames() {
    }

    static String of(Object account) {
        if (account instanceof StaffUser u) return u.getEmail();
        if (account instanceof Customer c) return c.getEmail();
        if (account instanceof Driver d) return "driver#" + d.getId();
        return String.valueOf(account);
    }

    static String actor(StaffUser u) {
        return u.getFullName() + " <" + u.getEmail() + ">";
    }
}
