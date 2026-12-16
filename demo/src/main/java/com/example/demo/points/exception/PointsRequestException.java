package com.example.demo.points.exception;

import com.example.demo.common.exception.ApplicationException;

/** A malformed points request (400) or a well-formed request with an unusable value (422). */
public class PointsRequestException extends ApplicationException {
    public PointsRequestException(int status, String detail) { super(status, detail); }
}
