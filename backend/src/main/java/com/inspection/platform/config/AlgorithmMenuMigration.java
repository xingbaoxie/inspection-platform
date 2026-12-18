package com.inspection.platform.config;

import java.util.Arrays;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationState;
import org.springframework.boot.autoconfigure.flyway.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AlgorithmMenuMigration {
  // V40.1 shipped after V41. Keep checksum validation and reject any other ignored migration.
  @Bean
  FlywayMigrationStrategy migrateAlgorithmMenu() {
    return flyway -> {
      var ignored = Arrays.stream(flyway.info().all())
          .filter(info -> info.getState() == MigrationState.IGNORED).toList();
      if (ignored.size() == 1 && "V40.1__algorithm_models_menu.sql".equals(ignored.get(0).getScript())) {
        Flyway.configure().configuration(flyway.getConfiguration()).outOfOrder(true).load().migrate();
      } else {
        flyway.migrate();
      }
    };
  }
}
