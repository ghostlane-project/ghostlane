### VK Teams lines connect on phones

On Android and iPhone, 1.0.531 refused an olcRTC line with the provider `vkteams` with "unsupported provider: \"vkteams\"": the phone's runtime knew the carrier only by its other name, `myteam`. It now takes both names, as the desktop apps and the CLI already did, and the line connects on every platform.
