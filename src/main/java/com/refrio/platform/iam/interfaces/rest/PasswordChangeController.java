package com.refrio.platform.iam.interfaces.rest;
import com.refrio.platform.iam.domain.model.AuthenticatedUser;
import com.refrio.platform.iam.domain.model.aggregates.UserAccount;
import com.refrio.platform.iam.domain.model.repositories.UserAccountRepository;
import com.refrio.platform.shared.domain.DomainException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.util.Map;
@RestController @RequestMapping("/api/v1/iam/users/me/password")
public class PasswordChangeController {
 private final UserAccountRepository users;private final PasswordEncoder encoder;private final EntityManager em;
 public PasswordChangeController(UserAccountRepository users,PasswordEncoder encoder,EntityManager em){this.users=users;this.encoder=encoder;this.em=em;}
 public record Input(String currentPassword,String newPassword){}
 @PostMapping @Transactional public Map<String,String> change(@AuthenticationPrincipal AuthenticatedUser actor,@RequestBody Input input){
  var user=users.byId(actor.id()).orElseThrow(()->new DomainException("No se encontró tu cuenta."));
  if(input.currentPassword()==null||input.currentPassword().getBytes(StandardCharsets.UTF_8).length>72||!encoder.matches(input.currentPassword(),user.passwordHash()))throw new DomainException("La contraseña actual es incorrecta.");
  String password=input.newPassword();
  if(password==null||password.length()<8)throw new DomainException("La nueva contraseña debe tener al menos 8 caracteres.");
  if(password.getBytes(StandardCharsets.UTF_8).length>72)throw new DomainException("La nueva contraseña es demasiado larga. Elige una más corta.");
  if(encoder.matches(password,user.passwordHash()))throw new DomainException("Elige una contraseña diferente de la actual.");
  users.save(new UserAccount(user.id(),user.username(),user.email(),encoder.encode(password),user.firstName(),user.lastName(),user.role(),user.subscriptionPlan(),user.sede()));
  em.createQuery("update PasswordResetTokenEntity t set t.usedAt = :now where t.userId = :id and t.usedAt is null").setParameter("now",Instant.now()).setParameter("id",actor.id()).executeUpdate();
  return Map.of("message","Contraseña actualizada.");
 }
}
