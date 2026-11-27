package org.jarvis.memory.hcr;

import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.transaction.TransactionException;

@RestControllerAdvice(assignableTypes = HcrController.class)
public class HcrExceptionHandler {
    @ExceptionHandler(HcrException.class)
    public ResponseEntity<HcrApi.Error> domain(HcrException error) {
        return ResponseEntity.status(error.status()).body(new HcrApi.Error(error.code(), error.getMessage()));
    }
    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    public ResponseEntity<HcrApi.Error> invalid(Exception error) {
        return ResponseEntity.badRequest().body(new HcrApi.Error("INVALID_REQUEST", "Request failed validation"));
    }
    @ExceptionHandler(DuplicateKeyException.class)
    public ResponseEntity<HcrApi.Error> duplicate(DuplicateKeyException error) {
        return ResponseEntity.status(409).body(new HcrApi.Error("MEMORY_EXISTS", "Memory ID already exists"));
    }
    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    public ResponseEntity<HcrApi.Error> database(RuntimeException error) { return domain(HcrException.unavailable("Database")); }
}
