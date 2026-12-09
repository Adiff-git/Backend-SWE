package com.example.demo.voucher.controller;
import jakarta.servlet.http.HttpServletRequest;
import com.example.demo.voucher.exception.InvalidVoucherRequestException;
import org.springframework.stereotype.Component;
@Component
public class VoucherRequestReader {
    public int[] readPage(HttpServletRequest request) {
        noBody(request);
        for(var entry:request.getParameterMap().entrySet()) {
            if(!(entry.getKey().equals("page") || entry.getKey().equals("size")) || entry.getValue().length!=1) throw new InvalidVoucherRequestException();
        }
        int page=number(request.getParameter("page"),0),size=number(request.getParameter("size"),20);
        if(size<1 || size>100) throw new InvalidVoucherRequestException();
        return new int[]{page,size};
    }
    public Long readDetail(HttpServletRequest request,String id) {
        noBody(request);
        if(!request.getParameterMap().isEmpty() || (request.getQueryString()!=null && !request.getQueryString().isEmpty()) || !id.matches("[1-9][0-9]*")) throw new InvalidVoucherRequestException();
        try {return Long.valueOf(id);} catch(NumberFormatException bad) {throw new InvalidVoucherRequestException();}
    }
    /** Reads a strict {"code":"..."} JSON body with no query string. */
    public String readClaimCode(HttpServletRequest request,byte[] body) {
        if((request.getQueryString()!=null && !request.getQueryString().isEmpty()) || !request.getParameterMap().isEmpty()) throw new InvalidVoucherRequestException();
        String type=request.getContentType();
        try {
            if(type==null || !org.springframework.http.MediaType.APPLICATION_JSON.isCompatibleWith(org.springframework.http.MediaType.parseMediaType(type))) throw new UnsupportedVoucherMediaException();
        } catch(org.springframework.http.InvalidMediaTypeException bad) {throw new UnsupportedVoucherMediaException();}
        if(body==null || body.length==0 || body.length>1024) throw new InvalidVoucherRequestException();
        String code=null;
        try(tools.jackson.core.JsonParser parser=JSON.createParser(body)) {
            if(parser.nextToken()!=tools.jackson.core.JsonToken.START_OBJECT) throw new InvalidVoucherRequestException();
            tools.jackson.core.JsonToken token;
            while((token=parser.nextToken())!=tools.jackson.core.JsonToken.END_OBJECT) {
                if(token!=tools.jackson.core.JsonToken.PROPERTY_NAME || !"code".equals(parser.currentName()) || code!=null) throw new InvalidVoucherRequestException();
                if(parser.nextToken()!=tools.jackson.core.JsonToken.VALUE_STRING) throw new InvalidVoucherRequestException();
                code=parser.getString();
            }
            if(parser.nextToken()!=null) throw new InvalidVoucherRequestException();
        } catch(InvalidVoucherRequestException invalid) {throw invalid;}
        catch(RuntimeException malformed) {throw new InvalidVoucherRequestException();}
        if(code==null || code.isBlank() || code.length()>128) throw new InvalidVoucherRequestException();
        return code;
    }
    static class UnsupportedVoucherMediaException extends com.example.demo.common.exception.ApplicationException {
        UnsupportedVoucherMediaException() {super(415,"JSON media type is required.");}
        @Override public String getCode() {return "VOUCHER_UNSUPPORTED_MEDIA_TYPE";}
    }
    private static final tools.jackson.core.json.JsonFactory JSON=tools.jackson.core.json.JsonFactory.builder().build();
    private int number(String value,int fallback) {
        if(value==null) return fallback;
        if(!value.matches("0|[1-9][0-9]*")) throw new InvalidVoucherRequestException();
        try {return Integer.parseInt(value);} catch(NumberFormatException bad) {throw new InvalidVoucherRequestException();}
    }
    private void noBody(HttpServletRequest request) {
        try {if(request.getInputStream().readAllBytes().length!=0) throw new InvalidVoucherRequestException();}
        catch(java.io.IOException bad) {throw new InvalidVoucherRequestException();}
    }
}
