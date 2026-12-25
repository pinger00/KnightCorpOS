"""Incremental complete sentences; tool results are handled by the existing non-stream path."""
import re

class SentenceBuffer:
    def __init__(self):
        self.pending = ''

    def feed(self, delta):
        self.pending += delta
        output = []
        while True:
            found = None
            for match in re.finditer(r'[.!?…](?=\s)', self.pending):
                tail = self.pending[:match.end()].split()[-1].lower()
                if tail in {'sr.', 'sra.', 'dr.', 'dra.', 'etc.', 'p.ej.'}:
                    continue
                found = match.end()
                break
            if found is None:
                return output
            sentence, self.pending = self.pending[:found].strip(), self.pending[found:].lstrip()
            if sentence:
                output.append(sentence)

    def finish(self):
        final, self.pending = self.pending.strip(), ''
        return [final] if final else []


def sentence_events(deltas, clean, unsafe, fallback, skip=None):
    accumulator = SentenceBuffer()
    answer = []
    for delta in deltas:
        for sentence in accumulator.feed(delta):
            text = clean(sentence)
            if unsafe(text):
                # The claim may be only a closing promise («lo apunto para la próxima»). After something was
                # already said, stop quietly instead of correcting it.
                text = fallback() if not answer else ''
                if text:
                    answer.append(text)
                    yield {'type': 'sentence', 'text': text}
                yield {'type': 'done', 'answer': ' '.join(answer)}
                return
            if text and answer and skip and skip(text):
                continue   # A filler offer after something real was said
            if text:
                answer.append(text)
                yield {'type': 'sentence', 'text': text}
    for sentence in accumulator.finish():
        text = clean(sentence)
        if unsafe(text):
            text = fallback() if not answer else ''
            if not text:
                break
        if text and answer and skip and skip(text):
            continue
        if text:
            answer.append(text)
            yield {'type': 'sentence', 'text': text}
    yield {'type': 'done', 'answer': ' '.join(answer)}
