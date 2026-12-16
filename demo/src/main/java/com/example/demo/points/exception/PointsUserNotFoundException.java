package com.example.demo.points.exception;

import com.example.demo.common.exception.ApplicationException;

public class PointsUserNotFoundException extends ApplicationException {
    public PointsUserNotFoundException() { super(404, "User not found"); }
}
