# DonutSMP Pay Animations (Fabric, Minecraft 26.2, client-side)

When a chat line like `Steve paid you $5.5K` arrives, a scene plays around you.
Payments from $0 (exclusive) up to $1T (inclusive) get an animation; anything above $1T is ignored.

13 tiers (one per power of ten): Coin Pop, Confetti Pop, Gold Fountain, Golden Ripples, Double Helix,
Money Rain, Firework Show, Lightning Crown, Portal Vortex, Supernova, Galaxy, Phoenix, Big Bang ($1T).
Inside a tier, the exact amount changes the colors/pattern and a bigger amount is denser.

## Test without a real payment
Type in chat (never sent to the server):
- `!testpay 5M`  - play the animation for $5M
- `!testpay next` - step through every tier in order

## If nothing happens on a real payment
Open `logs/latest.log` and search for `[PayAnim]`. Lines it didn't recognise are logged as
`Possible payment line did not match: ...`. Edit `config/payanim_regex.txt` (named groups: player, amount, suffix) to match.

## Build
Push to GitHub -> Actions tab -> download the `donutsmp-pay-animations` artifact -> put the jar in `mods/` with Fabric API.
