---
title: Glossary
---

# Glossary

Words and short forms used across the epics. Anywhere an acronym appears in an epic you can hover over it to see what it stands for; this page is the full list.

## Acronyms

| **Acronym** | **Stands for** | **What it means here** |
| --- | --- | --- |
| AI | Artificial Intelligence | The model that reads an uploaded picture, PDF or spreadsheet and suggests catalogue items or customers from it, for the user to check before adding. |
| CSV | Comma-Separated Values | A plain-text spreadsheet file: one row per line, with the cells separated by commas. |
| ISO | International Organization for Standardization | The body that publishes international standards. Its ISO 639-1 list gives each language a two-letter code, such as `en` for English, `el` for Greek and `ru` for Russian, which is how a customer's language is written. |
| JWT | JSON Web Token | The format of the tokens that keep someone signed in. A signed piece of text the app can check without looking anything up. |
| OTP | One-Time Passcode | A short code we send to someone to prove they own an email address or a phone number. It works once, and stops working after it expires. |
| PDF | Portable Document Format | A document file, typed or scanned. An uploaded PDF is read like a picture, all its pages as one source. |
| RFC | Request for Comments | An internet standards document. We use them to say exactly what counts as a valid email address, rather than inventing our own rule. |
| SKU | Stock-Keeping Unit | The business's own code for one variant of a catalogue item, such as a flavour or a size. Optional, and unique among the organization's variants that are not archived. |
| SMS | Short Message Service | A text message to a mobile phone. How we send a passcode when verifying a phone number. |
| UUID | Universally Unique Identifier | A long random id, written as 36 characters, used to point at one specific thing without anyone being able to guess it. |
| VAT | Value Added Tax | The sales tax charged on invoices. A VAT ID is the registration number a business, or a person trading, holds for it, such as `CY12345678L` in Cyprus. It is separate from the tax ID, and not everyone has one. |
| VIES | VAT Information Exchange System | The European Union's service for checking whether a VAT ID is real. Not used yet. |

## Terms

| **Term** | **What it means** |
| --- | --- |
| Epic | One area of the product, described from the user's side: what a person can do, in what order, and what the business expects to happen. The epics are the pages listed on the [home page]({{ site.baseurl }}{% link index.md %}). |
| Nearly expired | A phone passcode, in onboarding or a phone change, with 30 seconds or less left before it expires. Asking for a new one, or looking it up after a reload, treats it as already expired; entering it still works until it really expires. Emailed passcodes have no such margin. |
| Onboard stage | How far through sign up an account has got. Every account has exactly one, and each step only accepts people at the right stage. The stages run `EmailVerified` → `PasswordProvided` → `PhoneVerification` → `PhoneVerified`. An earlier `EmailVerification` stage was removed in issue 607. |
| Passcode | See **OTP** above. The epics say "passcode" in prose and "OTP" in the field tables, because that is what the field is called. |
| Resend timer | How long after a passcode was sent a new one may be asked for: 30 seconds. For the phone passcodes and the account-archive passcode, asking earlier is refused, unless the waiting phone passcode is nearly expired. For the sign-up and forgot-password email passcodes, asking earlier hands back the waiting passcode with its real time left and sends nothing. |
