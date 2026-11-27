package org.jarvis.memory.hcr;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.CannotCreateTransactionException;
import static org.assertj.core.api.Assertions.assertThat;

class HcrExceptionHandlerTest {
    @Test void databaseConnectionFailureBeforeSqlIsSafe503() {
        var result = new HcrExceptionHandler().database(new CannotCreateTransactionException("private database connection details"));
        assertThat(result.getStatusCode().value()).isEqualTo(503);
        assertThat(result.getBody()).isEqualTo(new HcrApi.Error("DEPENDENCY_UNAVAILABLE", "Database is unavailable"));
    }
}
