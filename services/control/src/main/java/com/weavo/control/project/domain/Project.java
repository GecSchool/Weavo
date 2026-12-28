package com.weavo.control.project.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.util.UUID;

@Entity
public class Project {
  @Id private UUID projectId;
  private UUID ownerId;
  private String name;
  private String collectionPurpose;
  private boolean emailEnabled;
  private String status;
  private UUID currentAnalysisId;
  private UUID currentJobId;

  protected Project() {}

  public boolean isAccessibleBy(UUID userId) {
    return ownerId.equals(userId) && isAccessible(status);
  }

  public static boolean isAccessible(String status) {
    return !"DELETING".equals(status) && !"DELETE_FAILED".equals(status);
  }

  public void updateSettings(String name, Boolean emailEnabled) {
    if (name != null) this.name = name;
    if (emailEnabled != null) this.emailEnabled = emailEnabled;
  }

  public UUID id() {
    return projectId;
  }

  public String name() {
    return name;
  }

  public String purpose() {
    return collectionPurpose;
  }

  public boolean emailEnabled() {
    return emailEnabled;
  }

  public String status() {
    return status;
  }

  public UUID currentAnalysisId() {
    return currentAnalysisId;
  }

  public UUID currentJobId() {
    return currentJobId;
  }
}
