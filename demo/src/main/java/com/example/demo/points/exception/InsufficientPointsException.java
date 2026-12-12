package com.example.demo.points.exception;

import com.example.demo.common.exception.ApplicationException;

public class InsufficientPointsException extends ApplicationException {
    public InsufficientPointsException() { super(409, "Not enough points"); }
    @Override public String getCode() { return "INSUFFICIENT_POINTS"; }
}
