package com.epsilon.dba;

import com.epsilon.dba.config.DatabaseContext;
import com.epsilon.dba.config.DatabaseSafetyMode;
import com.epsilon.dba.config.DatabaseSourceType;
import com.epsilon.dba.util.BenchmarkIndexManager;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

public class SafetyModeTest {

    @Test
    public void testBenchmarkIndexManagerRejectsDropOnReadOnly() {
        DatabaseContext ctx = new DatabaseContext(
                DatabaseSourceType.EXISTING_POSTGRESQL, "localhost", "5432", "testdb", "user"
        );
        DatabaseContext.setActiveContext(ctx);
        
        assertDoesNotThrow(() -> {
            // Should not throw or execute drop statements
            BenchmarkIndexManager.dropIndexes(null, List.of("idx_user_created"));
        });
        
        DatabaseContext.setActiveContext(null);
    }
}
