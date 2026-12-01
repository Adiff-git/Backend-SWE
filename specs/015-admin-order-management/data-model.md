# Data model

Order, OrderItem, user display name and existing inventory tables remain authoritative. V33 adds order_admin_transitions with order ID, actor user ID, previous status, new status and event instant. Cancellation reason remains on Order alongside its timestamp. Reads join only the user ID/display name. Add an order placement/ID index for stable administrative pagination.
