# Password reset specification

Users request a reset from the "Forgot password?" link on the login page. The system emails a reset link that is valid for one hour and can be used once.

The response to a reset request is the same whether or not the email address is registered, so the page never reveals whether an account exists.

A new password must be at least 12 characters, contain one uppercase letter and one digit, and must differ from the previous three passwords.

After a successful reset, every active session for the account is signed out.
