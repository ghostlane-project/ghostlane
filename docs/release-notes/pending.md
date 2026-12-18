### VK Teams lines connect on phones

On Android and iPhone, 1.0.531 refused an olcRTC line with the provider `vkteams` with "unsupported provider: \"vkteams\"": the phone's runtime knew the carrier only by its other name, `myteam`. It now takes both names, as the desktop apps and the CLI already did, and the line connects on every platform.

### Rooms follow a move while connected, on encrypted lists too

On iPhone and Android, an olcRTC line whose server moves it to a new room is kept up to date while connected: the app reads its server list again in the background and hands the new room over without a reconnect. For a list added from an encrypted link, that background read could not open the list, so a moved room was only picked up at the next connect. The background read now opens encrypted lists the way the app's own list update does, and a list that cannot be opened leaves the rooms as they were.
