# Nucleus notifications (macOS): a second button set strips the first one's actions

Upstream report draft for `dev.nucleusframework:nucleus.notification-common` 3.0.2.

## Repro

On macOS, from a packaged app:

1. Send a notification with buttons `A` and `B`. It shows both buttons.
2. Send a notification with different buttons `C` and `D`. It shows both buttons.
3. Send a notification with buttons `A` and `B` again. It shows no buttons.

## Cause

`MacOsDispatcher` keeps `categoryCache`, a map from the joined button titles to a category id
(`"ncm_${categoryCache.size}"`). When a new set arrives, `registerCategoryForButtons` builds the new
`NotificationCategory` and calls `registerAllCategories(newCategory)`. That function re-creates a
`NotificationCategory` for each id already in the cache, but with no actions, and passes the whole set to
`NotificationCenter.setNotificationCategories`. The earlier categories are therefore replaced by empty ones, and
notifications that use them lose their buttons. The same happens when `registerDismissOnlyCategory` adds
`ncm_dismiss`.

## Proposed fix

Cache the `NotificationCategory` objects, not only their ids. `registerAllCategories` then passes the cached
categories (with their actions) plus the new one to `setNotificationCategories`.

## Workaround in Scrcpy Vwr

`NucleusNotifier` records each button set in first-send order. After a send with a new set on macOS it calls
`NotificationCenter.setNotificationCategories` with categories rebuilt to match the dispatcher's ids
(`ncm_<index>`, actions `btn_<i>`, `FOREGROUND`, `CUSTOM_DISMISS_ACTION`).
