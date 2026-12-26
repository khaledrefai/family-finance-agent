"""Currency words people type next to an amount, for every currency a family can pick (core: Countries).

The core keeps each family's currency; an amount typed with any of these words is read the same way, and the
word itself is dropped. Signs (£ $ € ₹) are dropped too, so "£12 lunch" reads as 12 for "lunch".
"""

# Dirhams first (the UAE default), then the other currencies' codes and everyday names
WORDS = (r"(?:aed|dhs?|dirhams?|dhm|درهم|sar|riyals?|qar|egp|gbp|pounds?|quid|eur|euros?|usd|dollars?|bucks|"
         r"cad|aud|inr|rupees?|pkr)")
SIGNS = r"[£$€₹]"
