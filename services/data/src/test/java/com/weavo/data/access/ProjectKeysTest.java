package com.weavo.data.access;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class ProjectKeysTest {
  @Test
  void restrictsKeysToTheirProjectAndReadsRevocationImmediately(
      @Autowired JdbcClient db, @Autowired ProjectKeys keys) {
    var project = UUID.randomUUID();
    var id = UUID.randomUUID();
    var secret = UUID.randomUUID().toString();
    db.sql("INSERT INTO project_data_state(project_id,write_state) VALUES (?, 'ACTIVE')")
        .param(project)
        .update();
    db.sql("INSERT INTO api_key(key_id,project_id,name,secret_hash) VALUES (?,?,'example',?)")
        .param(id)
        .param(project)
        .param(ProjectKeys.hash(secret))
        .update();
    assertThat(keys.findActiveKey(project, secret)).contains(id);
    assertThat(keys.findActiveKey(UUID.randomUUID(), secret)).isEmpty();
    assertThat(keys.findActiveKey(project, ProjectKeys.hash(secret))).isEmpty();
    db.sql("UPDATE api_key SET revoked_at=now() WHERE key_id=?").param(id).update();
    assertThat(keys.findActiveKey(project, secret)).isEmpty();
  }
}
