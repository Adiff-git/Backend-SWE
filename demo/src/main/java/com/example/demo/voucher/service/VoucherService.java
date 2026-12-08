package com.example.demo.voucher.service;
import com.example.demo.voucher.dto.response.VoucherPreview;
import java.math.BigInteger;
import java.time.Instant;
public interface VoucherService { VoucherPreview getPreview(Long owner, Long grant, BigInteger base, Instant event);
    com.example.demo.voucher.dto.response.CheckoutVoucherQuote lockCheckoutVoucher(Long owner, Long grant, BigInteger base);
    com.example.demo.voucher.dto.response.CheckoutVoucherQuote lockCheckoutVoucher(Long owner, Long grant, BigInteger base, java.time.Instant event);
    com.example.demo.voucher.dto.response.VoucherWalletPage getWalletPage(Long owner,int page,int size,BigInteger base,Instant event);
    com.example.demo.voucher.dto.response.VoucherWalletDetail getWalletEntitlement(Long owner,Long grant,BigInteger base,Instant event);
    void redeemVoucher(com.example.demo.voucher.dto.response.CheckoutVoucherQuote quote, Long orderId);
    com.example.demo.voucher.dto.response.VoucherWalletPage getWalletPage(Long owner,int page,int size,BigInteger base);
    com.example.demo.voucher.dto.response.VoucherWalletDetail getWalletEntitlement(Long owner,Long grant,BigInteger base);
    /**
     * Resolves an entered code to the customer's wallet entitlement. An entitlement the customer already holds is
     * returned as is; otherwise one is granted when the voucher is claimable by code and active at {@code event}.
     * Joins the caller's transaction so a failed follow-up (such as applying it to the cart) undoes the grant.
     */
    com.example.demo.voucher.dto.response.VoucherCodeClaim claimByCode(Long owner, String code, Instant event);
}
