from collections import Counter
import pytest
from scripts.exchange_review import packet, compare
from scripts.check_writing import cases


def test_benchmark():
    rows = list(cases())
    assert len({en for _, en, _ in rows}) == 60
    assert Counter(kind for _,_,kind in rows) == dict(ok=25, grammar=15, meaning=10, spelling=10)


def test_exchange():
    current = packet([("key", '{"pack":{"stem":"draft"},"private":"excluded"}')])
    assert "private" not in str(current)
    vote = dict(key="key", decision="pass", reason="Checked", sha256=current["key"]["sha256"])
    assert compare(current, [vote]) == [vote]
    for invalid in ([vote, vote], [dict(vote,sha256="changed")], [dict(vote,decision="publish")]):
        with pytest.raises(ValueError):
            compare(current, invalid)
