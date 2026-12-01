package cl.duoc.cometranqui.security;

import java.util.Collection;

import org.springframework.security.core.GrantedAuthority;

/**
 * Versión de ComeTranqui que corresponde a cada grupo de Cognito (examen EFT):
 * <ul>
 *   <li>v1 — sin grupo o {@code user1}: solo login con Google (EP1).</li>
 *   <li>v2 — {@code user2}: además las ofertas, locales y notificaciones del scraper (EP2).</li>
 *   <li>v3 — {@code admin}: todo, más el dashboard en tiempo real y el panel de ingeniería.</li>
 * </ul>
 */
public final class VersionApp {

    public static final String ROL_USER2 = "ROLE_USER2";
    public static final String ROL_ADMIN = "ROLE_ADMIN";

    private VersionApp() {
    }

    public static int desde(Collection<? extends GrantedAuthority> autoridades) {
        boolean admin = false;
        boolean user2 = false;
        for (GrantedAuthority a : autoridades) {
            admin |= ROL_ADMIN.equals(a.getAuthority());
            user2 |= ROL_USER2.equals(a.getAuthority());
        }
        return admin ? 3 : user2 ? 2 : 1;
    }
}
