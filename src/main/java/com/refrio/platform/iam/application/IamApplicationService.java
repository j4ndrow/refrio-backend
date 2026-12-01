package com.refrio.platform.iam.application;
import com.refrio.platform.iam.domain.model.aggregates.UserAccount;
import com.refrio.platform.iam.domain.model.*;
import com.refrio.platform.iam.domain.model.repositories.UserAccountRepository;
import com.refrio.platform.iam.infrastructure.security.TokenService;
import com.refrio.platform.shared.domain.DomainException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
@Service
public class IamApplicationService {
 private final UserAccountRepository users;private final PasswordEncoder passwords;private final TokenService tokens;private final boolean allowSupervisor,allowPublicOperator;
 private final String supervisorCode,operatorCode;
 @Autowired
 public IamApplicationService(UserAccountRepository users,PasswordEncoder passwords,TokenService tokens,
     @Value("${app.bootstrap.allow-supervisor-registration:false}") boolean allowSupervisor,
     @Value("${REFRIO_SUPERVISOR_INVITATION_CODE:}") String supervisorCode,
     @Value("${REFRIO_OPERATOR_INVITATION_CODE:}") String operatorCode,
     @Value("${app.bootstrap.allow-operator-registration:false}") boolean allowPublicOperator){
  this.users=users;this.passwords=passwords;this.tokens=tokens;this.allowSupervisor=allowSupervisor;
  this.supervisorCode=supervisorCode;this.operatorCode=operatorCode;this.allowPublicOperator=allowPublicOperator;
 }
 public IamApplicationService(UserAccountRepository users,PasswordEncoder passwords,TokenService tokens,boolean allowSupervisor,String supervisorCode,String operatorCode){
  this(users,passwords,tokens,allowSupervisor,supervisorCode,operatorCode,false);
 }
 public IamApplicationService(UserAccountRepository users,PasswordEncoder passwords,TokenService tokens,boolean allowSupervisor){
  this(users,passwords,tokens,allowSupervisor,"","",false);
 }

 @Transactional
 public Map<String,Object> register(com.refrio.platform.iam.application.commands.RegisterUserCommand command){
  return register(command,null);
 }
 @Transactional
 public Map<String,Object> register(com.refrio.platform.iam.application.commands.RegisterUserCommand command,String invitationCode){
  return registerAccount(command.username(),command.email(),command.password(),command.firstName(),
      command.lastName(),command.role(),command.sede(),invitationCode);
 }
 public Map<String,Object> signIn(com.refrio.platform.iam.application.commands.SignInCommand command){
  return signIn(command.username(),command.password());
 }
 @Transactional public Map<String,Object> register(String username,String email,String password,String firstName,String lastName,String role,String plan,String sede){
  return registerAccount(username,email,password,firstName,lastName,role,sede,null);
 }
 private Map<String,Object> registerAccount(String username,String email,String password,String firstName,String lastName,String role,String sede,String invitationCode){
  if(username==null||username.isBlank()||email==null||!email.contains("@")||password==null||password.length()<8)throw new DomainException("Usuario, correo y contraseña de al menos 8 caracteres son obligatorios");
  String normalizedUsername=username.trim();
  String normalizedEmail=email.trim().toLowerCase(java.util.Locale.ROOT);
  if(users.usernameExists(normalizedUsername)||users.emailExists(normalizedEmail))throw new DomainException("El usuario o correo ya existe");
  String selectedRole=role==null?"Minorista":role;
  if("Supervisor".equals(selectedRole)&&!allowSupervisor&&!validCode(invitationCode,supervisorCode))
   throw new DomainException("Necesitas un código de invitación válido para registrarte como Supervisor");
  if("Operario".equals(selectedRole)&&!allowPublicOperator&&!validCode(invitationCode,operatorCode))
   throw new DomainException("Necesitas un código de invitación válido para registrarte como Operario");
  UserAccount created=users.save(new UserAccount(null,normalizedUsername,normalizedEmail,passwords.encode(password),firstName==null?"":firstName,lastName==null?"":lastName,selectedRole,"Basico",sede==null?"":sede));
  return Map.of("id",created.id(),"username",created.username(),"message","User created successfully");
 }
 private boolean validCode(String received,String expected){
  return expected!=null&&!expected.isBlank()&&received!=null
      &&MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),received.getBytes(StandardCharsets.UTF_8));
 }
 @Transactional(readOnly=true) public Map<String,Object> signIn(String username,String password){
  UserAccount user=users.byUsername(username==null?"":username).orElseThrow(()->new com.refrio.platform.iam.application.InvalidCredentialsException());
  if(!passwords.matches(password==null?"":password,user.passwordHash()))throw new InvalidCredentialsException();
  return Map.of("token",tokens.issue(new AuthenticatedUser(user.id(),user.username(),user.role())),"tokenType","Bearer","expiresIn",tokens.ttl(),"role",user.role());
 }
 @Transactional(readOnly=true) public UserAccount user(Long id){return users.byId(id).orElseThrow(()->new DomainException("Usuario inexistente"));}
}
