package com.example.demo.points.exception;

import com.example.demo.common.exception.ApplicationException;

public class PointsInvalidException extends ApplicationException {
    public PointsInvalidException() { super(422, "Points amount is invalid"); }
    @Override public String getCode() { return "POINTS_INVALID"; }
}
