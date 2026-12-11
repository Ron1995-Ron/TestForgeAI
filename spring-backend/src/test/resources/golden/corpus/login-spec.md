# Login specification

Users sign in with an email address and a password. The email field must be a valid address, and the password field is masked.

After five consecutive failed attempts within fifteen minutes, the account is locked for thirty minutes and the page shows "Too many attempts. Try again later." A wrong password shows "Invalid email or password." and never reveals which field was wrong.

A successful sign-in redirects the user to the dashboard. Sessions expire after thirty minutes of inactivity. The "Remember me" option keeps the session for fourteen days.

Users with two-factor authentication enabled are asked for a six-digit code after the password is accepted.
