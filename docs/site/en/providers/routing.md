# Routing you can send with a list

You can send rules that say which sites go direct and which through the tunnel.

The `routing` header holds a link in Happ's spelling, `happ://routing/add/<base64>` or `happ://routing/onadd/<base64>`, where the base64 is the profile's JSON. It says which sites go direct, which through the tunnel and which are blocked, and can name your own geo files (`Geositeurl`, `Geoipurl`). `happ://routing/off` or `routing-enable: 0` takes it back.

The customer sees it under **From your provider** in **Routing** and can switch it off. The customer's own rules win.

3x-ui and Remnawave can both send it. What is read from a profile, the limits of geo files and where to set it in each panel: [routing profiles](routing-profiles.md).
