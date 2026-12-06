# Clean-room policy

AnvilFit is AGPL-3.0. Some projects in the same space use licenses that are **incompatible**
with that, so we have to be careful about where code and designs come from.

## Rules

1. **SparkyFitness** (non-commercial "source-available" license): **never** copy, port,
   translate or "adapt" its code, SQL migrations, UI assets, icons or translations. Contributors
   (human or AI) writing AnvilFit code must not read SparkyFitness source while doing so. Its
   public user documentation may be read to understand *what* a feature does, never *how* it is
   implemented.
2. **wger** (AGPL-3.0): code is license-compatible, but any reused code must keep its copyright
   notices and be recorded below. The wger exercise database is CC-BY-SA: it can be imported as
   data, with attribution.
3. **OpenVitals** (AGPL-3.0): same as wger.
4. **Formulas from published research** (BMR equations, energy balance, HR zones) are not
   copyrightable. Implement them from the original paper or standard reference, and cite the
   source in a code comment.
5. Every third-party dependency must have a license compatible with AGPL-3.0 (MIT, BSD,
   Apache-2.0, LGPL, MPL-2.0, GPL-3.0, AGPL-3.0). Check before adding it.

## Provenance log

Record where each non-trivial feature's design came from.

| Feature | Design source |
|---|---|
| BMR: Mifflin-St Jeor | Mifflin MD et al., *Am J Clin Nutr* 1990;51:241-7 |
| BMR: Katch-McArdle | McArdle, Katch & Katch, *Exercise Physiology* (370 + 21.6 × lean mass kg) |
| Weight trend smoothing | Exponentially weighted moving average (standard technique) |
| Adaptive TDEE | Energy balance: expenditure = intake − Δstored energy, with ~7,700 kcal/kg of body-mass change (Wishnofsky 1958; Hall 2008 discusses its limits) |
| HR zones (% of max HR) | Standard 5-zone model (50/60/70/80/90 % HRmax) |
| HR max estimate | Tanaka H et al., *J Am Coll Cardiol* 2001;37:153-6 (208 − 0.7 × age) |
| Barcode check digits, UPC-E/UPC-A/EAN-13 | GS1 General Specifications (mod-10 check digit; UPC-A is EAN-13 with a leading 0) |
| Open Food Facts lookups | Open Food Facts public API documentation (v2 `GET /api/v2/product/{barcode}`, `nutriments.*_100g` in grams, salt = sodium × 2.5) |
| Barcode reading (web) | Browser `BarcodeDetector` (Shape Detection API spec); zxing-wasm library (MIT), used as a dependency |
| Health Connect data model | Android developer documentation (`androidx.health.connect.client.records`) |
