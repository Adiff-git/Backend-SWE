package com.example.demo.points.exception;

import com.example.demo.common.exception.ApplicationException;

public class PointsKeyConflictException extends ApplicationException {
    public PointsKeyConflictException() { super(409, "Key has already been used for a different points request"); }
    @Override public String getCode() { return "IDEMPOTENCY_KEY_CONFLICT"; }
}
