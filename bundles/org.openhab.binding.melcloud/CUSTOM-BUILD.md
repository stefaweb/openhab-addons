# MELCloud Binding 5.3.0 - Custom Build

This branch contains the MELCloud binding of openHAB 5.3.0 with thirteen additional changes for **MELCloud Home**.
It is a personal build, not an official openHAB release.

- Base: tag `5.3.0` of [openhab/openhab-addons](https://github.com/openhab/openhab-addons).
- One commit per change, so each one can be reviewed, reverted or moved to a later version separately.
- Each change also has its own branch based on `main`, intended for a pull request.
- In use with two Air-to-Air units (`ata-unit`). Air-to-Water units (`atw-unit`) are covered by unit tests only.

## Overview

| No. | Change                               | Type    | Branch                               | Upstream                                                            |
|-----|--------------------------------------|---------|--------------------------------------|---------------------------------------------------------------------|
| 1   | Outdoor temperature always undefined | Bug fix | `melcloud-home-outdoor-temperature`  | [#23168](https://github.com/openhab/openhab-addons/pull/23168) open |
| 2   | Wi-Fi signal never changes           | Bug fix | `melcloud-home-wifi-signal`          | Not submitted                                                       |
| 3   | Opposite command is not sent         | Bug fix | `melcloud-home-opposite-command`     | Not submitted                                                       |
| 4   | Polling stops on unexpected data     | Bug fix | `melcloud-home-poll-unexpected-data` | Not submitted                                                       |
| 5   | Actual fan speed                     | New     | `melcloud-home-actual-fan-speed`     | Not submitted                                                       |
| 6   | Idle realtime connection is closed   | Bug fix | `melcloud-home-keep-alive`           | Not submitted                                                       |
| 7   | Disconnected unit stays online       | Bug fix | `melcloud-home-disconnected-unit`    | Not submitted                                                       |
| 8   | Rejected requests go unnoticed       | Bug fix | `melcloud-home-http-status`          | Not submitted                                                       |
| 9   | Reconnection gives up or loops       | Bug fix | `melcloud-home-reconnect`            | Not submitted                                                       |
| 10  | Requests can overtake each other     | Bug fix | `melcloud-home-request-order`        | Not submitted                                                       |
| 11  | Energy of the last hour              | New     | `melcloud-home-last-hour-energy`     | Not submitted                                                       |
| 12  | Minor issues                         | Bug fix | `melcloud-home-minor-fixes`          | Not submitted                                                       |
| 13  | Energy of the current hour is frozen | Bug fix | `melcloud-home-current-hour-energy`  | Not submitted                                                       |

## Changes

### 1. Outdoor Temperature Always Undefined

- **Symptom:** the `outdoor-temperature` channel stays `UNDEF`.
- **Cause:** the `report/v1/trendsummary` response now uses capitalized JSON keys (`Datasets`, `Label`, `Data`, `X`, `Y`), which the binding did not recognize.
- **Change:** both spellings are accepted.
- **Verified:** unit tests, and in use with two units.

### 2. Wi-Fi Signal Never Changes

- **Symptom:** the `rssi` channel always shows 4.
- **Cause:** the `rssi` field of the `/context` response was observed to stay at -30, whatever the actual signal is.
- **Change:** the value is read from the `rssi` telemetry series every 30 minutes. The new channel `rssi-dbm` provides it in dBm.
- **Limits:** the last value is kept if the server does not answer. Air-to-Water units still use the old field.
- **Verified:** unit tests, and in use with two units.

### 3. Opposite Command Is Not Sent

- **Symptom:** a unit switched on and quickly off again may keep running.
- **Cause:** a poll shortly after a command can still report the previous state. The opposite command then looked redundant and was skipped.
- **Change:** recent commands are remembered for 120 seconds and taken into account before a command is skipped.
- **Verified:** unit tests only. The effect has not been observed in use yet.

### 4. Polling Stops on Unexpected Data

- **Symptom:** the channels are no longer updated although the bridge stays online.
- **Cause:** a `null` value in the response raised an unexpected exception, which cancelled the periodic poll.
- **Change:** such a response counts as a failed poll, and settings without a value are ignored.
- **Verified:** unit tests only. The effect has not been observed in use yet.

### 5. Actual Fan Speed

- **Need:** while `fan-speed` is set to Auto, the speed of the fan is unknown.
- **Change:** new read-only advanced channel `actual-fan-speed`, read from the `ActualFanSpeed` setting with every poll: 0 when stopped, 1 to 5 when running.
- **Verified:** unit tests, and in use with two units.

### 6. Idle Realtime Connection Is Closed

- **Symptom:** "MELCloud Home realtime connection lost; reconnecting" is logged several times per hour while the units are off.
- **Cause:** nothing is sent over the connection, so the WebSocket client closes it after its idle timeout.
- **Change:** a ping is sent every 60 seconds. If the previous ping is unanswered, the connection is dropped and reopened. A lost connection is logged once instead of twice.
- **Limits:** the server may still close the connection for its own reasons.
- **Verified:** unit tests, a local test server, and the MELCloud Home server answers the ping. The effect over a whole night is still to be confirmed.

### 7. Disconnected Unit Stays Online

- **Symptom:** a unit that lost its connection, e.g. its Wi-Fi, stays online and shows old values.
- **Cause:** the server keeps returning the last known state together with `isConnected: false`, but the binding did not read this flag.
- **Change:** the thing goes offline (`COMMUNICATION_ERROR`) and its channels keep their last state until the unit is connected again. Without the flag, nothing changes.
- **Limits:** the delay depends on when the server notices the disconnection. Commands are still sent to a disconnected unit.
- **Verified:** unit tests only. The effect has not been observed in use yet.

### 8. Rejected Requests Go Unnoticed

- **Symptom:** a command rejected by the server has no effect and leaves no message. A rejected poll can report all units as gone.
- **Cause:** the HTTP status was not available, so an error response was handled like a successful one.
- **Change:** requests are sent with the shared HTTP client, and any status other than 2xx and 304 counts as a failure.
- **Limits:** a failed command is not repeated.
- **Verified:** unit tests and a local test server. The real server rejects an invalid token as expected.

### 9. Reconnection Gives Up or Loops

- **Symptom:** after an unexpected answer during the login, the bridge stays offline until it is restarted. After a renewed login it can stay online although all polls fail.
- **Change:** only rejected credentials stop the retries, other rejections are retried after 1 to 60 minutes. The bridge only returns online after a successful poll. A missing token lifetime no longer causes a login loop, and only one renewal runs at a time.
- **Verified:** unit tests only.

### 10. Requests Can Overtake Each Other

- **Symptom:** with a slow server, two quick commands can arrive in the wrong order.
- **Change:** requests are queued, and the next one starts after the previous one has completed. Commands no longer block the calling thread.
- **Limits:** if the server does not answer, a command waits for the requests queued before it, up to 10 seconds each.
- **Verified:** unit tests only.

### 11. Energy of the Last Hour

- **Need:** `energy-consumed` covers the current hour and misses its last minutes, so its values cannot be added up.
- **Change:** new read-only advanced channel `energy-consumed-last-hour` with the complete value of the previous hour. The check that a value belongs to the current hour now understands the time format of the server.
- **Limits:** Air-to-Air units only. The value is read twice per hour, so use one value per hour when adding them up.
- **Verified:** unit tests, based on the time format and values of a real response.

### 12. Minor Issues

- The set temperature is rounded to the supported step, and ignored if the unit does not support it in any mode (Air-to-Air units only).
- A missing mode is shown as `UNDEF` instead of a default mode.
- A failed command is logged as a warning.
- Everything known about the previous unit is discarded when the `unitId` is changed.
- Credentials are only submitted over HTTPS.
- **Verified:** unit tests only.

### 13. Energy of the Current Hour Is Frozen

- **Problem:** `energy-consumed` keeps the first value of the hour, or stays `UNDEF`, because the server caches its answer by the start of the requested window, and the binding always asks from the full hour.
- **Change:** the window starts 1 to 60 minutes before the hour, depending on the current minute. The additional hour in the answer is ignored. Also applies to `energy-consumed-last-hour` and to the energy channels of Air-to-Water units.
- **Verified:** caching observed on the server, otherwise unit tests only.

## Differences to the Separate Branches

Changes 2, 5 and 11 each add a channel to existing things.
In this branch the channels are added in three steps, `rssi-dbm` with `thingTypeVersion` 1, `actual-fan-speed` with 2 and `energy-consumed-last-hour` with 3.
On the separate branches each of them uses version 1, so this has to be adapted when more than one is merged.

## Build

Java 21 and Maven are required.
Run this in the root folder of the repository:

```shell
mvn clean verify -pl :org.openhab.binding.melcloud
```

The result is `bundles/org.openhab.binding.melcloud/target/org.openhab.binding.melcloud-5.3.0.jar`.

## Installation

1. Use it with openHAB 5.3.0 only.
1. Uninstall the official MELCloud binding. Both must not be active at the same time.
1. Copy the JAR file to the `addons` folder of openHAB. Things, items and links are kept.

To go back, delete the JAR file and install the official binding again.
The channels `rssi-dbm`, `actual-fan-speed` and `energy-consumed-last-hour` are not available there.

## Staying in Sync With openHAB

- The separate branches are rebased on the current `main` before a pull request is opened. A branch with an open pull request is only changed for that pull request.
- This branch stays on the release it was built for.

## Moving to a Later openHAB Version

1. Check which changes are already included in the official binding, and leave them out.
1. Create a new branch from the tag of that version and cherry-pick the remaining commits.
1. Run the build with all tests before installing the result.
