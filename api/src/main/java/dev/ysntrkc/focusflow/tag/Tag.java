package dev.ysntrkc.focusflow.tag;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import dev.ysntrkc.focusflow.common.VersionedEntity;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "tags")
@Getter
@Setter
class Tag extends VersionedEntity {
  private String name;
  private String color;
}
