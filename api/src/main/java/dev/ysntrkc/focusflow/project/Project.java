package dev.ysntrkc.focusflow.project;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import dev.ysntrkc.focusflow.common.VersionedEntity;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "projects")
@Getter
@Setter
class Project extends VersionedEntity {
  private String name;
  private String color;
  private boolean archived;
}
