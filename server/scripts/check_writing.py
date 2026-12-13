"""Offline diagnostic only. No writes to the learning database."""
from collections import Counter
import random
import argparse
from typing import Literal
from pydantic import BaseModel
from learnlang.config import get_settings
from learnlang.ollama import Ollama, OllamaError

# Chinese | acceptable | style variant | grammar | meaning | spelling | extra acceptable/grammar
ROWS = """我昨天沒吃午餐。|I didn't have lunch yesterday.|I did not eat lunch yesterday.|I didn't ate lunch yesterday.|I ate lunch yesterday.|I didn't eat luch yesterday.|Yesterday I skipped lunch.
她每天搭火車上班。|She takes the train to work every day.|She goes to work by train every day.|She take the train to work every day.|She drives to work every day.|She takes the trian to work every day.|Every day she commutes to work by train.
我們得延後會議。|We need to postpone the meeting.|We've got to put off the meeting.|We must to postpone the meeting.|We must cancel the meeting.|We need to postpoen the meeting.|We have to put the meeting off.
請在星期五前回覆。|Please reply before Friday.|Please get back to me before Friday.|Please replying before Friday.|Please reply after Friday.|Please reply before Firday.|Please respond before Friday.
他已經寄出發票了。|He has already sent the invoice.|He's already sent the invoice.|He has already send the invoice.|He hasn't sent the invoice yet.|He has already sent the invoiec.|He already sent the invoice.
你可以開窗嗎？|Could you open the window?|Would you mind opening the window?|Can you opens the window?|Could you close the window?|Could you open the windwo?|Would you mind to open the window?
我上週買了一台電腦。|I bought a computer last week.|I purchased a computer last week.|I buy a computer last week.|I bought a computer last year.|I bought a computre last week.|I bought an computer last week.
我們正在等公車。|We're waiting for the bus.|We are waiting for a bus.|We are wait for the bus.|We're waiting for a train.|We're watiing for the bus.|We waiting for the bus.
如果下雨，我就待在家。|If it rains, I'll stay home.|I will stay at home if it rains.|If it rain, I'll stay home.|If it rains, I'll go out.|If it rains, I'll saty home.|If it rains, I will stayed home.
她明天會打電話給我。|She will call me tomorrow.|She'll give me a call tomorrow.|She will calls me tomorrow.|I'll call her tomorrow.|She will call me tomorow.|She will calling me tomorrow.""".splitlines()


def cases():
    for i, row in enumerate(ROWS):
        zh, *answers = row.split('|')
        for answer, kind in zip(answers, ['ok','ok','grammar','meaning','spelling','ok' if i < 5 else 'grammar'], strict=True):
            yield zh, answer, kind


class Verdict(BaseModel):
    label: Literal['ok', 'grammar', 'meaning', 'spelling', 'unsure']


class Explained(BaseModel):
    evidence: str
    label: Literal['ok', 'grammar', 'meaning', 'spelling', 'unsure']


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument("--explain", action="store_true")
    explain = parser.parse_args().explain
    s = get_settings()
    assert s.ollama_model == 'qwen2.5:7b'
    model = Ollama(s.ollama_url, s.ollama_model, num_predict=180 if explain else 48, keep_alive='1m')
    rows = list(cases())
    random.Random(23).shuffle(rows)
    counts = Counter()
    for zh, sentence, expected in rows:
        try:
            if explain:
                got = model.ask(Explained, 'Compare the Chinese source and English translation. First state evidence in one short sentence. Then choose label: ok for a fluent equivalent including paraphrases, spelling for a typo, grammar for a grammatical mistake, meaning for a mistranslation, unsure if unclear. Do not invent errors.', f'Source: {zh}\nTranslation: {sentence}', temperature=0, seed=23, retries=0).label
            else:
                got = model.ask(Verdict, 'Classify the English translation. Accept equivalent idioms, register and paraphrases as ok. Use grammar, meaning, spelling for errors or unsure if unclear.', zh+'\n'+sentence, temperature=0, seed=23, retries=0).label
        except OllamaError:
            got = 'error'
        counts[expected, got] += 1
        if got != expected:
            print(expected, got, sentence, flush=True)
    print(counts)
