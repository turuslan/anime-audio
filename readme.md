# Anime Audio

No time to re-watch your favourite anime?\
You are busy and can't look.\
But you can listen.

I wanted these features:

- listen to my collection of anime
- remember last episode and time, separately for each series
- sync to switch between devices
- works offline

## TODO

- media items db, instead of hardcoded items.json
  - sync items created/modified since last sync
- search and import audio from streaming sites

## NodeJS

Server for web version, downloading audio and syncing.

```bash
npm run start
```

## Android

Downloads audio and syncs from specified NodeJS server.
