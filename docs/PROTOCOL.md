# Unify wire protocol v1

Use UTF-8 JSON in WSS text messages. [Schema](../protocol/envelope.schema.json) documents the envelope and common payloads. Rust and Kotlin implement field checks directly. Limits apply in encoded bytes. Unknown types have no action. Malformed input can close the connection.

## Discovery and pairing

1. Discover `_unify._tcp.local.` with TXT keys `id` and `v=1`. Desktop listens on TCP 46017 for WSS and 46018 for HTTPS on eligible interfaces. Discovery only supplies candidate addresses.
2. A QR or .unify invitation is a JSON object containing version, id, name, os, host, port, cert, token and expires. The certificate is standard Base64 DER for unify.local. The token has two UUIDs without separators and expires after 120 seconds. No private key is exported.
3. Connect with pinned TLS to `wss://unify.local:46017/ws` using the selected IP. The server sends device.hello to * with nonce and versions [1]. Only version 1 is accepted. The device ID is Base64 SHA-256 of its uncompressed SEC1 P-256 public point.
4. Reply with device.pair.request for first use or device.hello for reconnect. Include name, os, caps, key (Base64 public point), signature (Base64 DER ECDSA with SHA-256) and the token on first use. Sign the exact UTF-8 string `unify/1|<nonce>|<server ID>|<client ID>`. TLS authenticates the server. Challenge verification authenticates the client.
5. A valid new request consumes the token. The host has 60 seconds to approve it. device.pair.accept includes name, os and the intersection of capability labels. device.pair.reject or disconnection ends the attempt. Stored permissions further restrict available features. An already trusted key reconnects using a new challenge. Remove trust on both devices after revocation.

## Envelope

Every event has version 1, a UUID id, a type, sourceDeviceId, targetDeviceId, a millisecond Unix timestamp and a JSON object payload. The total limit is 512 KiB. Use synchronized clocks. The general freshness window is 90 seconds old to 15 seconds ahead. Each session remembers 512 recent IDs and accepts at most 50 events per second. Desktop permits 32 concurrent incoming sockets and up to 20 new connections per listener pair per second.

| Events | Payload or behavior |
| --- | --- |
| connection.ping, connection.pong | Empty object. Heartbeats every 15 seconds. Stale sessions close after approximately 50–65 seconds. Retry delays grow from 1 to 32 seconds plus jitter. |
| device.status | battery as a percentage or null, charging, network. Name, OS and capabilities are supplied during pairing. |
| device.ring, device.revoke | Optional ringtone if explicitly enabled. Revocation removes trust locally and may close the connection before delivery. |
| clipboard.updated | mimeType text/plain, content and hash as Base64 SHA-256 of UTF-8 text. At most 65,536 bytes. Newest timestamp wins with event ID tie-break. Duplicate bodies suppressed for three seconds. Pending events expire after 60 seconds. |
| clipboard.image | Negotiated clipboard.png capability. Each part has its own envelope ID. All parts share a clipId UUID, copy timestamp, hash and total. Send data as slices of Base64 PNG, up to 262,144 characters per part, with index starting at zero. |
| clipboard.ack | eventId of the processed update or the shared image clipId. Acknowledgment can also indicate a duplicate or stale event. |
| file.offer | id, name, size in bytes, sha as Base64 SHA-256. At most 20 GiB per item and 24 active offers. |
| file.accept | The client can signal acceptance with id alone. The server issues id and a one-use ticket once accepted. |
| file.cancel, file.reject, file.complete | id. A verified download triggers completion. The HTTP upload response also signals completion. |
| notification.created, notification.updated | key, app, body, reply and at. Only approved apps and peers. |
| notification.dismissed, notification.reply | key and optional text. Android checks active actions. |
| call.incoming, call.active, call.ended | Call state only. |

Image receivers assemble one ordered sequence per connection. Part zero starts or restarts the sequence. The limit is 16 parts and 60 seconds. The hash is Base64 SHA-256 of the complete Base64 text. Check the hash and decode a PNG of at most 3 MiB, 4096 pixels per side and 8,388,608 pixels total. Apply the same clipboard ordering rules as for text. Both peers must enable image sync and allow clipboard access. History is local. Quick Share reuses file offers for files and clipboard.updated for explicitly shared Android text.

Discovery, connection state, negotiated capabilities and byte progress are currently derived locally. Reserved events include device.discover, device.connected, device.disconnected, device.capabilities, file.progress, call.missed, call.answer, call.reject, sms.received, sms.send, sms.status and error. They are not advertised as separate v1 operations.

## File data

The outbound WSS client makes an HTTPS GET (receive) or PUT (send) to /file/{id} on the next port with an Authorization Bearer ticket. TLS uses the same pin. HTTP/1.1, Content-Length, one request per connection, no redirects or chunked transfer encoding. The Rust server uses a restricted parser with an 8 KiB header limit. Validate the offered digest while streaming and publish only after verification. Cancel or disconnect invalidates the job. With phone.v1, file.accept may include offset. A new offer for the same peer, name, digest and size can reuse a partial. A fresh acceptance and ticket are required. The receiver supplies the retained byte count and the sender transmits the suffix. Content-Length reflects only the remaining bytes. Verify SHA-256 over the prefix and suffix together.

## phone.v1 extension

The capability advertises feature support. Device permissions and phone-side grants still determine availability. Older peers continue to use the original message set.

| Events | Behavior |
| --- | --- |
| folder.list | UUID request, opaque folder token (empty for root), offset and optional search query. Up to 80 entries per response. |
| folder.get | A request UUID and file token. The returned file.offer carries the request ID. Only an outstanding request with matching name and size can bypass manual acceptance. |
| folder.read | The read-only volume requests a byte offset and a length from 1 to 196608. Only tokens issued by the current session are valid. |
| folder.result, folder.closed | Results include the request ID with entries, Base64 content or an error. Closing invalidates cached links and the Finder listener. |
| screen.ready, screen.watch, screen.stop, screen.end | Session UUID scoped to the paired link. Camera, typing and gesture flags determine available controls. A viewer refreshes its subscription every 2.5 seconds. |
| screen.frame | Base64 JPEG of at most 245760 decoded bytes, up to 1024 pixels per side at the receiver. New frames replace previous frames in memory. |
| screen.gesture, screen.type | Current session and normalized start and end coordinates, or text for the active non-password input field. |
| phone.link, phone.media, phone.call, phone.message | A web URL for local review, playback action, call action or status message. No remote auto-launch of links or dialing. |
