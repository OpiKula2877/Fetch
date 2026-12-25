# Links in messages, 1.3.1

**Why.** An address in a message was plain text. To open it people had to copy it into a browser, on the phone and on the computer. One tap should open it in the browser the device uses, and the message should show what is behind it.

## What it does

- Every web address in a message is underlined and opens with one tap or click. `https://`, `http://`, `www.` and short forms such as `youtube.com/…` count. Older messages get this too.
- Holding a finger on a link, the right button and swiping still belong to the message.
- An address behind `||spoiler||` opens only after it was uncovered.
- A message with a link carries a card with the page's title, a line about it, a small picture and the real host. Tapping the card opens the link.
- Above the text field the card shows before sending and can be left out. Settings, Privacy, Link previews turns it off.

## Approaches

1. **The sender's device looks the page up** and puts the result into the encrypted message. Chosen: nobody who receives a link contacts the site before opening it.
2. Every receiver looks the page up. Rejected: sending a link would be enough to learn the IP address of everybody in a chat.
3. A server looks pages up. Rejected: Fetch has none, and it would learn every link.

The price of the first is that the site sees the sender's IP address, once, and that a link that works only once may be used up by the preview. The switch says the first.

## How

- `Links` in `core/common` finds addresses, `PageHead` reads a page's title and marks. Characters that turn the direction of text end an address.
- `PagePeek` in `core/nostr` asks the page: only https, only public addresses after every redirect, five hops, eight seconds, 1.5 MB of page and 5 MB of picture, no cookies, and nothing about Fetch in the request.
- `LinkCards` in `core/data` shrinks the picture to 13 kB at most. A sent message waits up to 2.5 seconds for its card and then goes without one. Later messages keep their order.
- The card is `Fx.Link`, an effect like the others, so versions before 1.3.1 show the words alone.
- A card is drawn only when its address is in the words, and it names the host from the address, not what the page or the sender claims.

## Left out

Quick replies from a notification get no card. There are no previews for `http://` addresses and no players inside the chat.
