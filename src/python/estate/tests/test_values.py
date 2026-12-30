import pytest

from massif_estate import values


def read(text, tmp_path):
    file = tmp_path / "site.env"
    file.write_text(text)
    return values.read(file)


@pytest.mark.parametrize(("line", "value"), [
    ("A=plain", "plain"),
    ("A=plain   # why", "plain"),
    ("A=with#inside", "with#inside"),
    ("A='single # kept $HOME'   # why", "single # kept $HOME"),
    ('A="double # kept"', "double # kept"),
    ("A=k=v", "k=v"),
    ("A=pa$$word", "pa$$word"),
    ("A=", ""),
    ("A=   # nothing yet", ""),
])
def test_a_line_gives_its_value_without_the_comment(line, value, tmp_path):
    assert read(f"# head\n\n{line}\n", tmp_path) == {"A": value}


@pytest.mark.parametrize("line", ["A=$(cat /etc/hostname)", 'A="${HOME}/x"', "A=`id`", "export A=1", "NOVALUE", "1A=x",
                                  'A="open', 'A="x" y', "A = x"])
def test_a_line_only_a_shell_could_read_is_refused_without_showing_it(line, tmp_path):
    with pytest.raises(values.Unreadable) as refused:
        read(f"FIRST=1\n{line}\n", tmp_path)
    assert "site.env, line 2" in str(refused.value)
    assert line not in str(refused.value)


def test_a_name_written_twice_is_refused(tmp_path):
    with pytest.raises(values.Unreadable, match="A stands there twice"):
        read("A=1\nA=2\n", tmp_path)


def test_a_question_mark_or_nothing_is_open_and_a_quoted_text_with_one_is_not():
    assert values.still_open({"A": "?", "B": "", "C": "why?", "D": "x"}) == ["A", "B"]
