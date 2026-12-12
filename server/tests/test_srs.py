import pytest

from learnlang.srs import local_date, next_interval


def test_ladder():
    intervals, current = [], 0
    for _ in range(7):
        current = next_interval(current, True)
        intervals.append(current)
    assert intervals == [1, 3, 7, 14, 30, 60, 60]


def test_wrong_goes_back_to_one_day():
    assert next_interval(14, False) == 1


def test_local_date_uses_client_offset():
    # 23:30 in Taiwan is still the 12th locally even though it is 15:30 UTC
    assert local_date("2026-12-12T23:30:00+08:00").isoformat() == "2026-12-12"
    with pytest.raises(ValueError):
        local_date("2026-12-12T23:30:00")
