from pipeline import pick_highlights, time_based_picks
import pipeline


def test_highlight_picker_returns_non_overlapping_clips():
    segments = [
        {"start": 0.0, "end": 30.0, "text": "Ternyata ini rahasia yang sangat penting!", "words": []},
        {"start": 31.0, "end": 61.0, "text": "Jangan sampai salah, ini fakta besar!", "words": []},
        {"start": 62.0, "end": 92.0, "text": "Cara mudah untuk memahami semuanya.", "words": []},
    ]
    picks = pick_highlights(segments, 3, 30)
    assert picks
    for left, right in zip(picks, picks[1:]):
        assert left[1] <= right[0]


def test_fallback_respects_clip_duration(monkeypatch):
    monkeypatch.setattr(pipeline, "run", lambda *args, **kwargs: "300")
    picks = time_based_picks("fake.mp4", 3, 45)
    assert len(picks) == 3
    assert all(0 < end - start <= 45.001 for start, end, _ in picks)
    assert picks[0][0] == 0
    assert picks[-1][1] == 300


def test_short_video_produces_one_clip(monkeypatch):
    monkeypatch.setattr(pipeline, "run", lambda *args, **kwargs: "20")
    assert time_based_picks("fake.mp4", 5, 30) == [(0.0, 20.0, 0.0)]
