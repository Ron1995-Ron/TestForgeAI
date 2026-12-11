# Shopping cart specification

A shopper adds an item to the cart from the product page. The quantity selector accepts whole numbers from 1 to 99.

Adding an item that is already in the cart increases its quantity instead of creating a second line.

The cart shows the subtotal, estimated tax, and shipping. Shipping is recalculated whenever a quantity changes.

Items stay in a signed-in user's cart for thirty days and in a guest cart for seven days. When a product goes out of stock, its cart line is marked unavailable and cannot be checked out until it is removed.
