"""Builds the quickstart section 4 sample pack in a scratch directory (not in the repo). Stdlib only."""
import os
import sys

OUT = sys.argv[1]
os.makedirs(OUT, exist_ok=True)


def pdf(pages, image_only=False):
    """Minimal PDF writer. pages: list of line lists (text PDF) or ignored when image_only."""
    objects = {}
    count = 2 + 2 * (1 if image_only else len(pages))
    # 1 catalog, 2 pages tree, 3 font (text) or image, then page/content pairs
    objects[1] = b"<< /Type /Catalog /Pages 2 0 R >>"
    page_ids = []
    if image_only:
        objects[3] = (b"<< /Type /XObject /Subtype /Image /Width 1 /Height 1 /ColorSpace /DeviceRGB "
                      b"/BitsPerComponent 8 /Length 3 >>\nstream\n\xff\x00\x00\nendstream")
        content = b"q 612 0 0 792 0 0 cm /Im1 Do Q"
        objects[4] = b"<< /Length %d >>\nstream\n%s\nendstream" % (len(content), content)
        objects[5] = (b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Contents 4 0 R "
                      b"/Resources << /XObject << /Im1 3 0 R >> >> >>")
        page_ids = [5]
        count = 5
    else:
        objects[3] = b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>"
        next_id = 4
        for lines in pages:
            body = [b"BT /F1 11 Tf 14 TL 72 740 Td"]
            for line in lines:
                escaped = line.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")
                body.append(b"(" + escaped.encode("latin-1") + b") '")
            body.append(b"ET")
            content = b"\n".join(body)
            objects[next_id + 1] = b"<< /Length %d >>\nstream\n%s\nendstream" % (len(content), content)
            objects[next_id] = (b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Contents %d 0 R "
                                b"/Resources << /Font << /F1 3 0 R >> >> >>" % (next_id + 1))
            page_ids.append(next_id)
            next_id += 2
        count = next_id - 1
    kids = b" ".join(b"%d 0 R" % pid for pid in page_ids)
    objects[2] = b"<< /Type /Pages /Kids [%s] /Count %d >>" % (kids, len(page_ids))

    out = bytearray(b"%PDF-1.4\n")
    offsets = {}
    for oid in sorted(objects):
        offsets[oid] = len(out)
        out += b"%d 0 obj\n" % oid + objects[oid] + b"\nendobj\n"
    xref = len(out)
    out += b"xref\n0 %d\n0000000000 65535 f \n" % (max(objects) + 1)
    for oid in range(1, max(objects) + 1):
        out += (b"%010d 00000 n \n" % offsets[oid]) if oid in offsets else b"0000000000 65535 f \n"
    out += b"trailer\n<< /Size %d /Root 1 0 R >>\nstartxref\n%d\n%%%%EOF\n" % (max(objects) + 1, xref)
    return bytes(out)


ACCEPTANCE = """# Login acceptance criteria

Sign-in requires a valid email address and a password of 8 to 64 characters.

Five failed attempts within 15 minutes lock the account for 30 minutes.

Incorrect credentials show a generic message that does not say which field was wrong.

A successful sign-in opens the order history page. The Sign in button is disabled while a request is in progress.
"""

API_NOTES = """Login API notes

POST /api/login takes an email and a password and returns a session token.
Failed attempts are counted per account. The counter resets after a successful sign-in.
The lockout response uses HTTP 423 and includes the time when the lock ends.
"""

with open(os.path.join(OUT, "login-acceptance.md"), "w", encoding="utf-8") as f:
    f.write(ACCEPTANCE)
with open(os.path.join(OUT, "login-api.txt"), "w", encoding="utf-8") as f:
    f.write(API_NOTES)
with open(os.path.join(OUT, "empty.txt"), "wb") as f:
    pass
with open(os.path.join(OUT, "notes.docx"), "wb") as f:
    f.write(b"PK\x03\x04 not really a word document")
with open(os.path.join(OUT, "over-11mb.txt"), "wb") as f:
    f.write(b"a" * 11_000_000)

with open(os.path.join(OUT, "login-spec.pdf"), "wb") as f:
    f.write(pdf([
        ["Login specification", "Five failed attempts within 15 minutes lock the account for 30 minutes."],
        ["The lock is released automatically when the 30 minutes end.",
         "A locked account shows a generic message and does not reveal whether the email exists."],
    ]))
with open(os.path.join(OUT, "image-only.pdf"), "wb") as f:
    f.write(pdf([], image_only=True))

# Twenty text pages for the SC-001 timing check.
twenty = []
for page in range(1, 21):
    twenty.append([
        f"Section {page}: shopping flow requirements for page {page}.",
        "The shopper signs in, adds items to the cart, and reviews the subtotal before checkout.",
        "Quantities accept whole numbers from 1 to 99. Shipping is recalculated when a quantity changes.",
        "Payment errors show a message that names the field and never shows card data.",
    ] * 3)
with open(os.path.join(OUT, "spec-20-pages.pdf"), "wb") as f:
    f.write(pdf(twenty))

print(sorted(os.listdir(OUT)))
