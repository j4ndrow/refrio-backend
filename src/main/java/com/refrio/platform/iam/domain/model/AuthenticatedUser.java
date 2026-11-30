package com.refrio.platform.iam.domain.model;
public record AuthenticatedUser(Long id,String username,String role) {
 public boolean supervisor(){return "Supervisor".equals(role);}
 public boolean operator(){return "Operario".equals(role);}
 public boolean warehouseStaff(){return supervisor()||operator();}
 public String inventoryAudience(){return warehouseStaff()?"Supervisor":"Minorista";}
}
