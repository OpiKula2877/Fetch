# Less battery in the background

## Why

A phone reported Fetch as a power-intensive app. In 1.2.4 an account with nothing going on kept the radio of the phone on for about 78 % of the time with the screen off, and woke the processor over 500 times a minute.

- Six relay connections, each with a ping of ours every 30 seconds and one of the relay about once a minute, never at the same moment. After each of them a phone's radio stays on for some seconds.
- Relays that don't work were tried every minute, for ever.
- Loops that looked every 1.5, 2, 5, 15 and 30 seconds whether there was something to do.
- After each break a relay sent the last two days again.

## What it does

- **Relays rest.** With the app open, or in a call, all relays are connected, as before. In the background all but two of the working ones stay, and never fewer than two. A phone that hosts a server, or that a computer works through, never keeps fewer than three. The change waits 20 seconds.
- **Resting relays are visited** every 15 minutes, by an alarm that Android may move and that also works in deep sleep. One that knew something the others didn't stays connected for a day.
- **Only what is new is asked for**, starting an hour before the connection ended. Everything is asked for every six hours, and after ten minutes without a word from any relay.
- **One question every four minutes** instead of a ping every 30 seconds. The answer comes from the relay itself, so a dead line is noticed.
- **Relays that don't work** are tried less and less often, down to every five minutes, and without a network not at all. A new network is used at once.
- **Loops became events.** Receipts, typing, disappearing messages, seats in calls and linked computers are looked at only while there are any.
- **On a computer** all relays stay connected. The moving backdrop rests five seconds after the user went to another program.

## Why messages still arrive

- Whoever writes with the app open sends to all relays, or to three of them when it is busy. A phone in the background keeps all but two, so at least one is shared.
- A phone that hosts and a member in the background share at least one as well, because the host never keeps fewer than three.
- What somebody writes from the background goes to the resting relays too. Receipts wait for the next visit.
- Someone without a signal may send hours later, under the old date. That is why everything is asked for after a time without any relay.

What remains: if a sender reaches only relays that rest at the receiver, the message comes with the next visit, up to about 26 minutes later. If it was also written more than an hour before it was sent, it can take six hours.

## Approaches

1. *Fewer connections in the background* (picked). Messages still come at once, and no server of ours is needed.
2. Push messages through Google. The best for the battery, but it needs a server and tells Google when somebody gets a message.
3. Looking every 15 minutes. That is what the Economy mode does already. Messages come late, so it stays a choice.
