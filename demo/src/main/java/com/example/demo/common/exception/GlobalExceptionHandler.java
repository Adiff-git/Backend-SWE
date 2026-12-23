package com.example.demo.common.exception;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import java.util.Map;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import lombok.RequiredArgsConstructor;
@RestControllerAdvice @RequiredArgsConstructor
public class GlobalExceptionHandler {
    private final ApiErrorFactory factory;
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> validation(MethodArgumentNotValidException failure,HttpServletRequest request) {
        Map<String,List<String>> fields=new LinkedHashMap<>();
        failure.getBindingResult().getFieldErrors().forEach(e->fields.computeIfAbsent(e.getField(),k->new ArrayList<>()).add(e.getDefaultMessage()));
        return response(factory.create(400,"Invalid input",request.getRequestURI(),fields));
    }
    @ExceptionHandler( {
        HttpMessageNotReadableException.class,MethodArgumentTypeMismatchException.class,ConstraintViolationException.class
    }
    )
    public ResponseEntity<ApiError> invalid(Exception failure,HttpServletRequest request) {
        // Jackson wraps exceptions raised by domain-aware request setters.
        // Preserve the safe domain status, particularly an unavailable Media dependency.
        if(failure instanceof HttpMessageNotReadableException) {
            for(Throwable cause=failure.getCause();cause!=null;cause=cause.getCause()) {
                if(cause instanceof ApplicationException application) return response(factory.from(application,request.getRequestURI()));
            }
        }
        return response(factory.create(400,"Invalid input",request.getRequestURI(),Map.of()));
    }
    @ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
    public ResponseEntity<Void> notAcceptable(HttpMediaTypeNotAcceptableException failure) {
        return ResponseEntity.status(406).build();
    }
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> failure(Exception failure,HttpServletRequest request) {
        ResponseEntity<ApiError> response=response(factory.from(failure,request.getRequestURI()));
        if(failure instanceof ApplicationException application && !application.getHeaders().isEmpty()) {
            var headers=new org.springframework.http.HttpHeaders();
            headers.putAll(response.getHeaders());
            application.getHeaders().forEach(headers::set);
            return new ResponseEntity<>(response.getBody(),headers,response.getStatusCode());
        }
        return response;
    }
    private ResponseEntity<ApiError> response(ApiError error) {
        ResponseEntity.BodyBuilder response = ResponseEntity.status(error.getStatus())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON);
        if (error.getStatus() == 401) {
            response.header("WWW-Authenticate", "Bearer");
        }
        return response.body(error);
    }
}
