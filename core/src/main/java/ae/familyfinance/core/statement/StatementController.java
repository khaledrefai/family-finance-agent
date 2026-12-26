package ae.familyfinance.core.statement;

import ae.familyfinance.core.auth.CurrentMember;
import ae.familyfinance.core.statement.StatementService.Statement;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/statement")
public class StatementController {

    private final StatementService statements;

    public StatementController(StatementService statements) {
        this.statements = statements;
    }

    /**
     * The family's money statement for one month (this month by default, up to 12 back): what came in, what went out
     * and moves between boxes, newest first. {@code account}: one bank account, card or cash box, with its running
     * balance. Parents only.
     */
    @GetMapping
    public Statement statement(@AuthenticationPrincipal Jwt jwt, @RequestParam(required = false) UUID account,
                               @RequestParam(required = false) String month) {
        return statements.statement(CurrentMember.from(jwt), account, statements.month(month));
    }
}
