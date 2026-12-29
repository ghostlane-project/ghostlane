# Start here

Ghostlane runs the list you serve. There is no provider id to register, and the app tells nobody about your customers.

1. **Give your customers a button.** Its link is `ghostlane://add/` with your list's address after it: `ghostlane://add/https://sub.example.com/abc123`.
2. **Check that the list opens.** Paste its address in the app. A list served for another client usually opens as it is.
3. **Send a name and an end date**, if your panel does not yet. See the [headers](headers.md).

> [!TIP]
> To see what your list answers, ask it as the app does:
>
> ```text
> curl -sD - -o /dev/null -A 'Ghostlane/1.0.560 (olcbox)' -H 'x-hwid: test-device' https://sub.example.com/abc123
> ```

The full description is in [For providers](../../../providers.md) in the repository.
