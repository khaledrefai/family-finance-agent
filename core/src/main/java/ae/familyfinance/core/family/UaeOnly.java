package ae.familyfinance.core.family;

import ae.familyfinance.core.common.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Stops the parts of the app that only work for UAE families paying in dirhams (see {@link Countries#uaeFeatures}). */
@Component
public class UaeOnly {

    private final JdbcClient db;

    public UaeOnly(JdbcClient db) {
        this.db = db;
    }

    public boolean applies(UUID family) {
        return db.sql("SELECT country = 'AE' AND currency = 'AED' FROM family WHERE id = ?").param(family)
                .query(Boolean.class).optional().orElse(false);
    }

    /** {@code what} finishes "... only works in the UAE for now", for example "Price search looks in UAE shops, so it". */
    public void require(UUID family, String what) {
        if (!applies(family)) {
            throw new ApiException(HttpStatus.CONFLICT, what + " only works for families in the UAE paying in dirhams for now");
        }
    }
}
