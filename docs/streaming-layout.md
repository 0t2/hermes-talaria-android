# Streaming history on the JVM

`StreamingLayoutTest` replays 32 snapshots of a growing reply against 100, 1,000
and 5,000 stored messages. It covers two stages of a conversation.

- **Before a receipt.** The user opens a chat and asks a question. The latest
  known row is the last stored message. Each update appends the question and
  growing reply to the same history. The test also repeats this case with
  a new reaction on the second stored message.
- **With receipts.** Each frame replaces the second, penultimate and last
  stored messages by row ID. It inserts a notice before the last replacement and
  appends the next question and its streaming reply.

The test counts indexed reads after building the history once. It checks the
visible rows and compares consecutive lists and their prefixes, as Compose
does when updating the chat. The average read budget per frame is two before
a receipt and 12 with receipts, regardless of history size. CI runs these
checks without timing the machine.

## Reproduce locally

Use JDK 21 and the project's Android SDK. From the repository root, run

```sh
TALARIA_STREAM_BENCHMARK=1 ./gradlew --max-workers=1 :app:testDebugUnitTest \
  --rerun --tests me.zerot2.talaria.ui.transcript.StreamingLayoutTest
grep 'rows=' app/build/test-results/testDebugUnitTest/TEST-me.zerot2.talaria.ui.transcript.StreamingLayoutTest.xml
```

The optional timings and allocation counts cover `layOver`, the list size and
the last reply's text length for the case with receipts. They use prebuilt
snapshots, warm up with nine replays and report
the median of nine more replays, divided by 32. Allocation counts come from the
JVM's current thread and appear as `null` when unavailable. JIT compilation and
host load can change the timings between runs.

## Example measurements

Before a receipt, the previous list comparison read both histories for the
whole list and again for the prefix on each of 31 transitions. In a JDK 21
run this meant 12,400, 124,000 and 620,000 reads respectively. Reusing the
same prefix and comparing only the live items reduced these to zero for
all three sizes. With one reaction to apply, looking up that message by key
took 32 reads for each size, one per frame.

With receipts, the earlier implementation copied
the visible list on each update. The new one stores replacements and insertions
against a single history and uses them for equality checks when the edited
positions agree. Reads count access to the original history over all 32 frames.

| Stored messages | Reads before | Reads after | Bytes per frame before | Bytes per frame after |
| ---: | ---: | ---: | ---: | ---: |
| 100 | 3,296 | 288 | 2,681 | 1,457 |
| 1,000 | 32,096 | 288 | 6,281 | 1,505 |
| 5,000 | 160,096 | 288 | 21,913 | 1,505 |

Text matching against newer stored rows, error recovery, a full transcript
export and Android rendering have separate costs.
