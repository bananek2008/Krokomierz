# Krokomierz — A Few More Steps

Natywna aplikacja Android. Główny identyfikator pakietu: `pl.afewmoresteps.app`. Interfejs nie korzysta z WebView ani z witryny internetowej.

## Funkcje

- krokomierz działający w tle: systemowy licznik kroków jako źródło prawdy, detektor jako rezerwa oraz filtrowany akcelerometr dla urządzeń bez czujników kroków;
- odzyskiwanie pomiarów po restarcie procesu i telefonu, rozliczanie kroków detektora przy powrocie licznika skumulowanego oraz atomowy zapis punktów kontrolnych;
- natychmiastowe przekazywanie zaakceptowanych kroków do otwartej aplikacji;
- płynne odświeżanie wyniku na ekranie głównym i w statystykach bez czekania na synchronizację;
- dzienny wynik, suma, rekord, dystans, kalorie, aktywny czas, statystyki i wykres;
- dopasowanie interfejsu do bezpiecznego obszaru Androida (pasek stanu, wycięcia i nawigacja);
- mapa, zapisane miejsca, rejestrowanie tras, dziennik i osiągnięcia;
- rejestracja i logowanie e-mail/hasło;
- panel administratora;
- natywny edytor wyglądu aplikacji dla administratora: teksty, grafiki, przyciski, panele, kształty, warstwy, pozycje, rozmiary, kolory, akcje, animacje, cofanie/ponawianie i zapis konfiguracji ekranów w bazie.

## Kompilacja i pobieranie APK

Workflow: `.github/workflows/android.yml`.

- Każde uruchomienie kompiluje wariant Debug, publikuje instalacyjny plik **Krokomierz-Preview-APK** w Artifacts i tworzy GitHub Pre-release z APK oraz ZIP-em całego repozytorium (z katalogiem `.github`, dokumentacją, Androidem i backendem).
- Wariant Preview ma identyfikator `pl.afewmoresteps.app.preview` i nazwę „A Few More Steps Preview”. Można go zainstalować obok dotychczasowej aplikacji. To wersja testowa, a nie aktualizacja obecnej instalacji.
- Wariant Release zachowuje identyfikator `pl.afewmoresteps.app` i trafia do GitHub Releases wyłącznie wtedy, gdy jest dostępny oryginalny klucz podpisujący.

Wydania i pobieranie APK: https://github.com/bananek2008/Krokomierz/releases

Uruchomienia i logi kompilacji: https://github.com/bananek2008/Krokomierz/actions

## Zgodność aktualizacji z poprzednią aplikacją

Poprzednia wersja była podpisana certyfikatem o odcisku SHA-256:

`f7f675d1e21b145aa9cabdb3f58678f934bb534b578285e5a99b727c05e196c8`

Aby zainstalować nowy Release na istniejącej aplikacji bez odinstalowania, musi zostać użyty ten sam prywatny klucz JKS. Workflow weryfikuje odcisk certyfikatu i zatrzymuje publikowanie, jeśli podpis jest inny.

W ustawieniach repozytorium GitHub → Settings → Secrets and variables → Actions wymagane są:
- `AFMS_KEYSTORE_BASE64` — oryginalny plik JKS zakodowany Base64;
- `AFMS_KEYSTORE_PASSWORD` — hasło magazynu;
- `AFMS_KEY_ALIAS` — alias klucza;
- `AFMS_KEY_PASSWORD` — hasło klucza.

Klucza prywatnego ani haseł nie wolno umieszczać w publicznym repozytorium.

## Edytor wyglądu aplikacji\n\nEdytor jest dostępny wyłącznie w panelu administratora w zakładce „Więcej”. Obsługuje pięć ekranów: start, statystyki, mapa, dziennik i więcej. Zmiany istniejących elementów są zapisane jako konfiguracja `target:<id>`, a nowe elementy mają własne pozycje i warstwy. Konfiguracje są przechowywane globalnie w tabeli `app_ui_documents` i pobierane przez wszystkich zalogowanych użytkowników. Backend edytora znajduje się w `backend/afmsui/` i działa jako Neon Function `afmsui`; zapis wymaga aktywnej sesji administratora.\n\nWłasne grafiki są przechowywane jako skompresowane obrazy w dokumencie ekranu. Aby zachować szybkość pobierania i limity żądań, edytor zmniejsza duże obrazy przed zapisem.\n\n## Reset administratora

Interfejs zawiera trzy tryby: dzienny reset kroków, reset wszystkich kroków oraz reset całego konta bez usuwania konta, sesji ani roli administratora. Każda operacja wymaga kodu i dodatkowego potwierdzenia.

Kod backendu znajduje się w `backend/afmsreset/`. Funkcja Neon `afmsreset` jest wdrożona na gałęzi produkcyjnej, a kod administratora jest zapisany jako tajna zmienna `AFMS_RESET_CODE` po stronie Neon — nie znajduje się w repozytorium ani w APK. Reset wymaga aktywnej sesji administratora, podania kodu i dodatkowego potwierdzenia. Operacja całego konta usuwa dane użytkownika, ale nie usuwa rekordu konta, sesji ani roli administratora.

## Struktura

- `android/` — kompletny projekt natywnej aplikacji Android;
- `backend/afmsreset/` — backend resetów administratora dla Neon;\n- `backend/afmsui/` — backend edytora wyglądu i punktów kontrolnych czujnika;
- `.github/workflows/android.yml` — kompilacja, artefakt Preview i warunkowe publikowanie Release.
