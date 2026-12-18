package com.inspection.platform.config;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AlgorithmMenuMigrationTests {
  @Test void upgradeExistingV41WithoutIgnoringValidation(@TempDir Path scripts) throws Exception {
    var url = "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1";
    var location = "filesystem:" + scripts;
    Files.writeString(scripts.resolve("V41__existing.sql"), "create table items (id int primary key);");
    Flyway.configure().dataSource(url, "sa", "").locations(location).load().migrate();
    Files.writeString(scripts.resolve("V40.1__algorithm_models_menu.sql"), "insert into items values (1);");
    Files.writeString(scripts.resolve("V42__rename.sql"), "update items set id=2 where id=1;");
    var migration = new AlgorithmMenuMigration().migrateAlgorithmMenu();
    var flyway = Flyway.configure().dataSource(url, "sa", "").locations(location).load();
    migration.migrate(flyway);
    migration.migrate(flyway);
    try (var connection = DriverManager.getConnection(url,"sa","");
         var result = connection.createStatement().executeQuery("select id from items")) {
      assertTrue(result.next());
      assertEquals(2, result.getInt(1));
      assertFalse(result.next());
    }
    Files.writeString(scripts.resolve("V41__existing.sql"), "drop table items;");
    assertThrows(org.flywaydb.core.api.FlywayException.class, () -> migration.migrate(flyway));
  }
}
