// Where the family lives and which currency it counts in (core: /api/family/place, ae.familyfinance.core.family).
// The UAE with dirhams is the default. Only 2-decimal currencies are offered: all money is kept in hundredths.
import { call } from "./api";
import type { MoneyView } from "./live";

export type How = "CONVERTED" | "SAME_NUMBERS" | "NONE";

export interface CountryOption { code: string; name: string; currency: string }
export interface CurrencyOption { code: string; name: string }

export interface PlaceView {
  country: string;
  countryName: string;
  currency: string;
  currencyName: string;
  uaeFeatures: boolean;
  uaeOnly: string[]; // what is switched off outside the UAE, in the app's words (empty in the UAE)
  demo: boolean;
  hasAmounts: boolean; // false: nothing saved yet, so a currency change just changes the label
  countries: CountryOption[];
  currencies: CurrencyOption[];
  lastChange: {
    fromCountry: string; toCountry: string; fromCurrency: string; toCurrency: string; how: How;
    rate: number | null; changedAt: string;
  } | null;
}

export interface Preview {
  how: How;
  rate: number | null;
  lines: { what: string; before: MoneyView; after: MoneyView }[];
}

export interface PlaceChange { country: string; currency: string; how?: How; rate?: string }

// The same list as the core's Countries.ALL, for the sign-up page (which has no login yet to ask the core).
export const COUNTRIES: CountryOption[] = [
  { code: "AE", name: "United Arab Emirates", currency: "AED" },
  { code: "SA", name: "Saudi Arabia", currency: "SAR" },
  { code: "QA", name: "Qatar", currency: "QAR" },
  { code: "EG", name: "Egypt", currency: "EGP" },
  { code: "GB", name: "United Kingdom", currency: "GBP" },
  { code: "IE", name: "Ireland", currency: "EUR" },
  { code: "DE", name: "Germany", currency: "EUR" },
  { code: "FR", name: "France", currency: "EUR" },
  { code: "NL", name: "Netherlands", currency: "EUR" },
  { code: "US", name: "United States", currency: "USD" },
  { code: "CA", name: "Canada", currency: "CAD" },
  { code: "AU", name: "Australia", currency: "AUD" },
  { code: "IN", name: "India", currency: "INR" },
  { code: "PK", name: "Pakistan", currency: "PKR" },
];

export const CURRENCIES: CurrencyOption[] = [
  { code: "AED", name: "UAE dirham" },
  { code: "SAR", name: "Saudi riyal" },
  { code: "QAR", name: "Qatari riyal" },
  { code: "EGP", name: "Egyptian pound" },
  { code: "GBP", name: "British pound" },
  { code: "EUR", name: "Euro" },
  { code: "USD", name: "US dollar" },
  { code: "CAD", name: "Canadian dollar" },
  { code: "AUD", name: "Australian dollar" },
  { code: "INR", name: "Indian rupee" },
  { code: "PKR", name: "Pakistani rupee" },
];

export const placeApi = {
  get: () => call<PlaceView>("/api/family/place"),
  preview: (b: PlaceChange) => call<Preview>("/api/family/place/preview", { method: "POST", body: JSON.stringify(b) }),
  change: (b: PlaceChange) => call<PlaceView>("/api/family/place", { method: "PUT", body: JSON.stringify(b) }),
};
