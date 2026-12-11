import sys
src = open("/tmp/phase8/make_samples.py", encoding="utf-8").read()
exec(src.split("ACCEPTANCE = ")[0], globals())  # brings in pdf() and OUT only; no sample files rewritten
pages = []
for page in range(1, 21):
    lines = []
    for n in range(1, 51):
        lines.append(f"p{page}.{n:02d} The shopper signs in, adds items to the cart, reviews the subtotal, "
                     f"and checks out with a saved address; quantities accept 1 to 99 and shipping updates.")
    pages.append(lines)
with open(os.path.join(OUT, "spec-20-pages-dense.pdf"), "wb") as f:
    f.write(pdf(pages))
print("dense pdf bytes:", os.path.getsize(os.path.join(OUT, "spec-20-pages-dense.pdf")))
