import pytest
from conftest import mode
from simplon.manifest.context import TaskRefused

from massif_estate import commands, values


def test_the_named_secrets_are_random_and_the_others_are_open(estate):
    assert commands.secrets() == 0
    held = values.read(estate.secrets)
    assert len(held["ACME_DB_PASSWORD"]) == 48 and held["ACME_DB_PASSWORD"] != held["ACME_ADMIN_PASSWORD"]
    assert values.still_open(held) == ["ACME_DNS_TOKEN", "BOX_A_TOKEN", "BOX_A_GHCR_USER", "BOX_A_GHCR_PASSWORD",
                                       "ESTATE_USER", "ESTATE_PASSWORD"]


def test_only_its_owner_reads_the_file(estate):
    commands.secrets()
    assert mode(estate.secrets) == 0o600 and mode(estate.secrets.parent) == 0o700


def test_no_value_is_printed(estate, capfd):
    commands.secrets()
    said = "".join(capfd.readouterr())
    assert str(estate.secrets) in said
    assert not [value for value in values.read(estate.secrets).values() if len(value) > 1 and value in said]


def test_a_file_that_is_there_is_never_overwritten(estate):
    estate.secrets.parent.mkdir(parents=True)
    estate.secrets.write_text("ACME_DB_PASSWORD=running\n")
    with pytest.raises(TaskRefused, match="is already there"):
        commands.secrets()
    assert estate.secrets.read_text() == "ACME_DB_PASSWORD=running\n"


def test_a_name_to_generate_that_no_environment_calls_secret_is_refused(estate):
    estate.manifest.write_text(estate.manifest.read_text().replace("generate: [", "generate: [ACME_TYPO, "))
    with pytest.raises(TaskRefused, match="ACME_TYPO"):
        commands.secrets()
    assert not estate.secrets.exists()
