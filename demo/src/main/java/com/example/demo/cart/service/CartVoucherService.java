package com.example.demo.cart.service;
import com.example.demo.cart.dto.response.CartResponse;
public interface CartVoucherService { CartResponse applyVoucher(Long owner, Long grant); void removeVoucher(Long owner);
    com.example.demo.voucher.dto.response.VoucherWalletPage getWalletPage(Long owner,int page,int size);
    com.example.demo.voucher.dto.response.VoucherWalletDetail getWalletEntitlement(Long owner,Long grant);
    /** Adds the voucher with this code to the wallet; rate-limited per customer. */
    ClaimedVoucher claimVoucherCode(Long owner, String code);
    /** Applies the voucher with this code to the cart, adding it to the wallet when needed; rate-limited per customer. */
    CartResponse applyVoucherCode(Long owner, String code);
    record ClaimedVoucher(com.example.demo.voucher.dto.response.VoucherWalletDetail voucher, boolean created) {} }
