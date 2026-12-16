package com.weavo.auth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

@SpringBootTest
class AuthApplicationTests {

  @Test
  void loadsWithMigratedTables(@Autowired JdbcClient db) {
    var tables =
        db.sql(
                """
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = current_schema() AND table_name IN ('account', 'refresh_session')
                """)
            .query(String.class)
            .list();
    assertThat(tables).containsExactlyInAnyOrder("account", "refresh_session");
  }
}
