package com.refrio.platform.iam.application;

import com.refrio.platform.iam.domain.model.AuthenticatedUser;
import com.refrio.platform.iam.domain.model.aggregates.UserAccount;
import com.refrio.platform.iam.domain.model.repositories.UserAccountRepository;
import com.refrio.platform.shared.domain.DomainException;
import com.refrio.platform.shared.domain.ForbiddenOperationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.Set;

@Service
public class DemoPlanService {
    private static final Set<String> PLANS = Set.of("Basico", "Profesional", "Empresarial");
    private final UserAccountRepository users;

    public DemoPlanService(UserAccountRepository users) { this.users = users; }

    @Transactional
    public String select(AuthenticatedUser actor, String plan) {
        if (actor == null || actor.id() == null) {
            throw new ForbiddenOperationException("Debes iniciar sesión para elegir un plan");
        }
        if (plan == null || !PLANS.contains(plan)) {
            throw new DomainException("Selecciona un plan de demostración válido");
        }
        UserAccount user = users.byId(actor.id())
            .orElseThrow(() -> new DomainException("Usuario inexistente"));
        users.save(new UserAccount(user.id(), user.username(), user.email(), user.passwordHash(),
            user.firstName(), user.lastName(), user.role(), plan, user.sede()));
        return plan;
    }
}
