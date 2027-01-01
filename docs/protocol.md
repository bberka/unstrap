# How unstrap talks to the strap

The Bluetooth messages unstrap sends to the Amazfit Helio Strap and what it gets back. This page covers only what unstrap uses. The code in [`protocol/`](../protocol) is the full detail, and its tests run against a simulated strap.

It was worked out from the Zepp app by static analysis, then tried on a real strap. Not every part has been tried, so each section says which it is:

- **Seen on the strap:** we sent it and logged the reply, on firmware 3.27.0.1 unless another version is named.
- **Read only:** we know it from reading. It may be wrong.

All numbers of more than one byte are little-endian. `u8`, `u16` and `u32` are unsigned. Bytes are written in hex.

## Contents

1. [Bluetooth layout](#bluetooth-layout)
2. [Connecting](#connecting)
3. [Messages](#messages)
4. [Login](#login)
5. [Encryption](#encryption)
6. [Endpoints](#endpoints)
7. [Settings](#settings)
8. [Live heart rate](#live-heart-rate)
9. [Steps](#steps)
10. [Workouts](#workouts)
11. [History](#history)
12. [Buzzing](#buzzing)
13. [Firmware update](#firmware-update)
14. [Adding something new](#adding-something-new)

## Bluetooth layout

Seen on the strap.

The strap advertises as `Amazfit Helio Strap`, with services `180D` and `FEE0`. Four-digit IDs in the first table use the strap maker's base `0000xxxx-0000-3512-2118-0009af100700`, unless they are marked as standard.

| Service | Characteristic | Use |
|---|---|---|
| `FEE0` (standard base) | `0016` | Phone to strap messages. The strap's receipts come back here |
| `FEE0` | `0017` | Strap to phone messages. The phone writes its receipts here |
| `FEE0` | `0005` | History data packets |
| `1530` | `1531`, `1532` | Firmware update: commands and data |
| `180A` (standard) | `2A25`, `2A27`, `2A28` | Serial number, hardware and firmware version |
| `180D` (standard) | `2A37` | Standard heart rate, used when the strap has no live heart rate endpoint |

## Connecting

Seen on the strap.

1. Turn on notifications for `0016` and `0017`.
2. Write `01` to `0016`. The strap answers `02 02 01 00`: channel version 2, encryption on. unstrap stops on anything else.
3. Ask for the list of endpoints, `03` on endpoint `0000`. The reply is `04`, a `u16` count, then a `u16` endpoint and a "needs encryption" byte for each.
4. [Log in](#login).
5. Set the clock, then read the versions, the battery, the feature list and the packet size.

The strap pings about every 6 hours with `03` on `0015`. The phone answers `04`.

## Messages

Seen on the strap.

A message goes to one endpoint. It is cut into packets that fit the connection:

| Packet | Bytes |
|---|---|
| First | `03`, flags, `00`, message number, packet number, `u32` length, `u16` endpoint, data |
| Next ones | `03`, flags, `00`, message number, packet number, data |
| Receipt | `04 00`, message number, status, packet number |

Flags: `01` first packet, `02` last packet, `04` send a receipt, `08` encrypted. The length is the length before encryption. Receipt status 1 is received, 2 wrong message, 3 packet lost, 4 bad format, 5 unknown endpoint.

Replies follow one of two styles, depending on the endpoint: the request's first byte plus one, or `10`, the request's first byte and a status. The value that means "OK" also differs, so each part of the code checks its own.

## Login

Seen on the strap, with a strap that is already paired. The first pairing needs Zepp's server, so unstrap doesn't do it.

On endpoint `0082`, replies start with `10`, the request's first byte and a status. Status 1 is OK.

1. `00` asks what kind of login the strap wants. unstrap goes on without an answer.
2. `04 02 00 02` and the phone's 48-byte public key. The strap answers with 16 random bytes and its own public key.
3. `05`, then the random bytes encrypted twice: once with the auth key, once with the session key.

The keys are for ECDH on curve B-163, as 24-byte little-endian numbers, X then Y. The shared secret is the X of the result. The session key is bytes 8 to 23 of the shared secret, XORed with the 16-byte auth key.

A wrong auth key was refused in step 3 with status `25`.

## Encryption

Seen on the strap.

AES-128 in ECB mode, only for the endpoints that ask for it. Before encrypting, a message gets a `u32` counter, then a `u32` CRC-32 of the message and counter, then zeros up to a multiple of 16. The key is the session key with every byte XORed with the message number.

The first counter is bytes 0 to 3 of the shared secret for the phone, and bytes 4 to 7 for the strap. Each message adds one.

## Endpoints

The ones unstrap uses. The strap lists 28.

| Endpoint | Use | Encrypted |
|---|---|---|
| `0000` | Endpoint list | |
| `000A` | [Settings](#settings) | Yes |
| `000F` | Alarms | |
| `0015` | Packet size and ping | |
| `0016` | [Steps](#steps) | |
| `0017` | Birthday, sex, height and weight | Yes |
| `0018` | [Buzz patterns](#buzzing) | Yes |
| `0019` | [Workouts](#workouts) | Yes |
| `001A` | [Find strap](#buzzing) | Yes |
| `001D`, `0048` | [Live heart rate](#live-heart-rate) | |
| `0022` | PAI | |
| `0028` | Which features the strap has | |
| `0029` | Battery and charging | |
| `0032` | Sleep version | |
| `0047` | Clock | |
| `0049` | The strap's own readiness score | |
| `004B` | [History](#history) | |
| `0082` | [Login](#login) | |

## Settings

Seen on the strap for reading, the heart rate interval, activity heart rate and heart rate push. The other writes are read only.

Settings sit in numbered groups, and each has a key, a type and a value. `03` reads a group or some of its keys, `05` writes, and `06 01` means the write worked. The strap pushes `04` when a setting changes.

- A write must carry the group's version from the last read.
- The strap doesn't list its keys in order. A key or group it doesn't have must be skipped.
- "Not worn" is a setting too. The strap pushes it about an hour after it comes off and doesn't push when it goes back on. Reading it gives the right answer at once.

## Live heart rate

Seen on the strap.

| Endpoint | Bytes | Meaning |
|---|---|---|
| `001D` | `04 01` | Open. `05 00` is OK |
| `001D` | `04 02` | Keep open, every 10 seconds |
| `001D` | `04 00` | Close |
| `0048` | `03 01` | Start sending. The strap answers `04 01` |
| `0048` | `03 00` | Stop sending |
| `0048` | `05`, `u16` heart rate | From the strap, once a second |

The heart rate comes as long as `0048` is started, whatever `001D` says. The keep-alive can answer `05 03`, "closed", while readings go on.

## Steps

Seen on the strap, on firmware 3.25.

`03` on `0016` reads today's totals. `05 01` turns updates on and `05 00` turns them off. An update starts with `07`. After it comes a flags byte, then the steps as `u32`, then the fields the flags name, among them distance and calories.

## Workouts

Seen on the strap, except where noted.

Endpoint `0019`. When a workout starts on the phone, unstrap tells the strap, which then keeps its own record of it. Replies are `10`, the request's first byte and a status, 1 for OK.

| Bytes | Meaning |
|---|---|
| `01` | Version. The strap has version 3 |
| `02`, sport, `00`, keep a record, recovery heart rate | Prepare |
| `03 01`, `u32` 6, start time, seconds so far | Start |
| `03 02`, `u32` 4, seconds so far | Pause. `03 03` resumes, `03 04` ends, `03 05` throws it away |
| `05` | Still paused, every 5 seconds (read only) |
| `06 00` | Which workout is open |
| `11`, state | From the strap: it changed the state itself |
| `14` or `12`, … | From the strap: live numbers, once a second. Only `14` has been seen |
| `13 00` | From the strap: heart rate is back to normal (read only) |

After a reconnect, the same start time is sent again and the strap goes on with the workout it has.

Sports 1 to 4 (running, treadmill, walking and cycling) send no live numbers.

### Live numbers

```
14 00 24010086 01000000 02000000 57 00000000 57 57 00000000
      list 1   list 2   seconds  hr
```

This is a rowing workout, 2 seconds in, at 87 bpm.

After two bytes comes a `u32` that says which fields follow, one bit each. **If its highest bit is set, another such list comes next.** The fields start after the last list. Heart rate is bit 5 of the first list. Before it come the fields of bits 0 to 3, four bytes each, when they are set. A heart rate of 0 means the strap has no reading.

Indoor fitness sends one list and rowing sends two. A decoder that reads the fields straight after the first list takes the seconds for the heart rate, which is what went wrong in [#150](https://github.com/sayed0am/unstrap/issues/150).

unstrap records the heart rate from `0048` in every workout. It uses the live numbers here only to know that the strap has no reading, or when `0048` goes quiet.

## History

Seen on the strap.

Commands go over `004B` and the data arrives on characteristic `0005`. Replies start with `10`, the request's first byte and a status, 1 for OK.

1. `00` gives the version and the kinds of data the strap has.
2. `01`, kind, the time to start from, `01`. The time is `u16` year, then month, day, hour, minute, second and the time zone in quarter hours. The reply gives the size as `u32` and the time of the first record. Size 0 means nothing new.
3. `02` starts the transfer. Each packet is a counter byte and data. The strap ends with `10 02 01` and a CRC-32 of the data.
4. `03` and a result code closes it, also when something failed.

The data may be zlib-compressed. The start reply says so. Reading activity doesn't remove it from the strap. After a workout the strap pushes `11` and a kind to say it has something new.

| Kind | What |
|---|---|
| 1, 88 | Activity by the minute, and its longer form |
| 5, 6, 59 | Workout summary, detail and training effect |
| 18, 19 | Stress, single and all day |
| 37, 38, 39 | Blood oxygen: single, asleep and events |
| 46 | Skin temperature by the minute |
| 56, 57 | Breathing rate asleep, and events |
| 58, 61, 70 | Resting, daily highest and recovery heart rate |
| 66 | Sleep plan |
| 72 | Sleep stages |
| 73, 78 | Heart rate variability: RMSSD and SDNN |
| 74 | Breathing disturbances in the night |
| 76, 87 | Heart rate by the second |

The order and the conditions are in `ZeppJobs.kt`, the record layouts in `RecordParsers.kt` and `Workouts.kt`.

## Buzzing

Seen on the strap.

- **Pattern** (`0018`): `03`, scene, `01 01`, number of pairs, then a `u16` of milliseconds on and one off for each pair. `04 01` is OK. 18 pairs in one pattern work. Many short pulses feel softer than one long one.
- **Find strap** (`001A`): `03` buzzes until `06` is sent. Tapping the strap doesn't stop it.

## Firmware update

Read only. No update from unstrap is on record in our strap tests, so treat this part with care.

Commands go to `1531` and data to `1532`. Replies are `10`, the command and a status, 1 for OK.

| Command | Meaning |
|---|---|
| `D0` | Protocol version and how much to send between checks |
| `D1` | State. Must be 0 or 7 before going on |
| `D2` | File type, `u32` size, `u32` CRC-32, chunk size, mode, `FF` |
| `D3 01` | Start. `D3 00` goes on from where it stopped |
| `D4` | From the strap: bytes received so far |
| `D5` | Check the file |
| `D6` | Apply it. Only after `D5` worked |

## Adding something new

A new command needs a log from a real strap: the firmware version, the bytes sent and the reply. [CONTRIBUTING.md](../CONTRIBUTING.md#the-strap) has the rules. Mark it here as seen or read only.
