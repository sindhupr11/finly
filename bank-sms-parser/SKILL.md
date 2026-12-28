---
name: bank-sms-parser
description: Build and test a personal parser that turns someone's own bank SMS into transactions (account, spend or money in, amount, date, rough merchant), without the message text reaching the AI agent. Pulls SMS from the person's Android phone with adb, masks everything private, has them label messages on an offline page, writes rules from masked shapes, and proves the rules on months they weren't written from. Use this whenever someone wants to parse, categorise or extract transactions from bank, card, UPI or payment SMS, build an expense or budget tracker from bank texts, fix a tracker that finds wrong accounts or misses spends, or work with bank messages privately, even if they don't say "parser".
compatibility: Python 3.9+, adb, and an Android phone with USB debugging. A web browser for the offline pages.
---

# Bank SMS parser

Help one person build rules for **their own** few banks. General trackers try to cover every bank and get accounts wrong. Two or three banks reuse a handful of wordings, so a small set of tested rules can be very accurate.

Two ideas make this work:

1. **The person reads the messages. You read shapes.** Bank SMS hold names, balances, account digits and OTPs, and anything you read is sent to an AI service. The kit shows you `Acct <A1> debited for <AMT> on <DATE>; __ credited.`, which is enough to write a rule.
2. **A score only counts on messages the rules haven't seen.** Rules always look perfect on the month they were written from.

## Privacy rules

- Never open, print, search or screenshot anything in `private/`: not the database, not the pages. That includes one-off scripts that print message text. Use the kit's output only.
- If you need to know something the kit doesn't show, ask the person, or compute a count or yes/no answer that contains no message content.
- Ask the person not to paste messages or type account digits into the chat, and not to open files from `private/` in an editor that shares its selection with you. If they do share a phrase, use the wording and leave out the details.
- Only work with messages from the person's own phone, or a phone whose owner has agreed.
- Tell the person plainly what you do see: sender codes, counts, dates, common banking words, and whatever they type. Masking uses a list of allowed words and hides everything else, so it is strict, but a merchant whose name is made only of ordinary banking words would still show.

In Claude Code, offer to add this to the project's `.claude/settings.json` as a backstop. It blocks direct file reads, not every possible script:

```json
{ "permissions": { "deny": ["Read(./private/**)"] } }
```

## Setup

Run everything from the person's project folder. `KIT` below means `python3 <this skill's folder>/scripts/kit.py`.

1. Check `adb devices`. If the phone isn't listed, have them turn on Developer options and USB debugging, connect it, unlock it and accept the prompt.
2. `KIT init` creates `config.json` (the rules, safe to share) and `private/` (never shared, ignored by git).
3. Set the money and date format in `config.json` for their country before going further. The defaults suit India.

| Setting | Meaning |
|---|---|
| `currency` | Ways the currency is written, such as `["Rs", "INR", "₹"]` or `["$", "USD"]` |
| `currency_after` | `true` if amounts can look like `12.50 EUR` |
| `decimal` | `"."` or `","` |
| `minor_digits` | 2 for most currencies, 0 for yen, 3 for Kuwaiti dinar |
| `day_first` | `false` for 12/31/2026 |

This reads SMS only. Android doesn't keep old app notifications, and RCS chats and iPhones aren't covered. If a bank only sends app notifications, say so early.

## The process

### 1. Pull one recent month

`KIT pull 2026-12`, then `KIT senders`. Messages from ordinary phone numbers are skipped, because those are people. If a bank texts from an ordinary number, add `--also NUMBER`.

Some phones block SMS access over USB. If nothing comes back, look for an extra USB debugging security option in Developer options.

### 2. Choose the banks

The same bank often texts from many names (`AX-MYBANK-S`, `VM-MYBANK-T`), so the kit groups them by the middle part. Show the person the list, and ask which codes are their banks and which accounts and cards they have. Put the codes in `config.json`:

```json
"banks": { "MYBANK": "My Bank" }
```

With their agreement, run `KIT prune` to delete everyone else's messages. Later pulls then store only these banks, and list the other codes so a missing one can be spotted.

`KIT accounts` lists account numbers as `A1`, `A2` and so on. The person can see which digits each one stands for at the top of the page in the next step. Ask them to name the ones that are theirs, and add those:

```json
"accounts": { "A1": { "name": "Savings" }, "A2": { "name": "Credit card" } }
```

Extra aliases are normal. They can come from numbers inside payment IDs, so ignore any the person doesn't recognise.

### 3. The person labels the month

`KIT page label 2026-12`, then open the file for them or give them its path. Agree on these before they start, because unclear labels turn into wrong rules:

- **Spend:** money left the account. Refunds are **Money in**.
- **Not a transaction:** OTPs, offers, failed payments, and notices about something that *will* be debited.
- **Card bill payments:** a spend from the bank account, but the card purchases were already counted. Label them Spend, and note that the app should let the person exclude them from budgets.

Filtering by bank, searching for a phrase and marking everything shown makes this quick. They save a file, and you load it with `KIT import-labels PATH`.

### 4. Write rules from the shapes

`KIT shapes` groups messages into masked shapes with counts. Add `--label Spend` to narrow it. Ask the person what patterns they noticed as well, since they have seen the real text and often spot the key phrase first.

```json
{
  "name": "My Bank savings: debited for",
  "account": "A1",
  "type": "Spend",
  "all": ["Acct {A1} debited for {AMT}"],
  "none": ["will be"]
}
```

- `all` patterns must all match, and `none` patterns must not. They are regular expressions, ignore case, and see line breaks as single spaces.
- `{A1}`, `{AMT}` and `{DATE}` stand for that account number, any amount and any date.
- The first matching rule wins, so put exact rules first.
- `type` is `Spend`, `Money in` or `Not a transaction`.
- A rule only applies to its account's bank. Use `"bank": "MYBANK"` instead of `account` if a message has no account number.
- Mark loose rules with `"review": true`, so the app asks the person instead of counting them.

Prefer a bank's exact phrase over a single word like "debited". One message can say both "debited" and "credited", as in `debited for <AMT>; <shop> credited`.

If a banking word is masked and you need it, ask the person whether it's safe, then add it to `safe_words`. Never add names or shops.

### 5. Score, and look at both kinds of mistake

`KIT score` compares the rules with the labels and shows each mistake as a shape. Loosening a rule to catch missed spends often starts catching things that aren't, so compare both numbers after every change. Report misses and false matches separately.

If a mistake is really a wrong label, let the person decide, and say that the label changed and not the rule.

### 6. Test on an unseen month

This is the real test, so don't change the rules until it's scored.

1. `KIT pull 2026-11`, then `KIT page verify 2026-11`.
2. The person clicks **Correct**, or picks the right answer. Skipped messages come first, because missed spends hide there.
3. Load their file, run `KIT score 2026-11`, and **write down this first score** before fixing anything. It is the honest one.
4. Add rules for new wordings, then run `KIT score` on every month, so a fix for one can't break another.
5. Repeat with another new month until the first score is at least 98%, or the person is happy with it.

Expect new wordings in the second month. Card fees, bank transfers and reversals are rare, so one month never has them all.

### 7. Amount, date and merchant

The kit takes the **first amount** in a message, since later ones are usually balances or limits. It takes the first believable date, and otherwise uses the day the SMS arrived. If a wording breaks either assumption, add an `"amount"` pattern with one group to that rule.

Merchant is a rough guess, to be corrected in the app. Add patterns with one group under `merchant`, or inside one rule:

```json
"merchant": ["; (.+?) credited\\.", " towards (.+?)\\. RRN"]
```

Run `KIT page details 2026-12` for each month. It shows 3 messages for each rule with the values next to the text. Ask the person to look for wrong amounts or dates, and not to worry about merchant names.

### 8. Check amounts against balances

If an account's messages include the balance after each payment, add a pattern with one group for it, then run `KIT balances`:

```json
"accounts": { "A1": { "name": "Savings", "balance": "Avl Bal: ?([\\d,.]*\\d)" } }
```

The old balance plus or minus the amount should equal the new balance. This checks amounts without anyone reading them. Use it for bank accounts, not for a card's available limit.

A gap isn't always a wrong amount. Texts arrive out of order, two charges can both show the final balance, and banks sometimes send no text at all. The kit handles the first and lists the rest with dates for the person to look up.

### 9. Finish

- `KIT clean` deletes the pages, which hold full messages.
- Suggest keeping `private/sms.db` as the test set for future rule changes. If they don't need it, tell them to delete `private/`.
- They can share `config.json`. It uses `A1` and not real digits, but have them check the account names, merchant patterns and safe words first.

## Handing the rules to an app

Run `KIT export`. It writes two files into `private/`:

- `app-setup.json` has the banks, accounts, rules and formats. The app should import this file and have none of it built in. It contains real account digits, so it goes straight to the person's own phone and is never shared.
- `app-tests.json` has every stored message with the kit's answer. Run the app's own reader against it and require identical results before trusting it, because regular expressions behave slightly differently between languages. Print only counts and message ids.

Pass these lessons on to whoever builds the app:

- **Never create accounts automatically.** The person adds their own, and unknown numbers go to review.
- **Unsure means not counted** until the person confirms it.
- **Never merge duplicates automatically.** Real payments can share an amount, a merchant and a time, for example several autopays on the same day. Offer it, and compare reference numbers first.
- **Allow adding by hand**, because banks don't text about everything.
- **Store money as whole paise or cents**, not decimals.

## Reporting to the person

Lead with the score and what it means. Always say which month it's from and whether the rules had seen that month. Don't present a score from a month you used to write the rules as proof that they work.
