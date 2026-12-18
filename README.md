# Krokomierz — A Few More Steps

Natywna aplikacja Android o identyfikatorze pakietu `pl.afewmoresteps.app`. Projekt nie korzysta z WebView ani strony WWW jako interfejsu.

## Aplikacja

- natywny krokomierz działający w tle;
- aktualizacja ekranu aplikacji po zdarzeniu czujnika;
- dzienny wynik, dystans, kalorie, aktywny czas, statystyki, historia i rekord;
- mapa, zapisane miejsca, rejestrowanie tras, dziennik i osiągnięcia;
- rejestracja i logowanie e-mail/hasło;
- panel administratora.

## Reset administratora

Interfejs ma trzy tryby: dzienny, wszystkie kroki i całe konto. W każdym przypadku aplikacja wymaga kodu administratora i dodatkowego potwierdzenia. Kod jest sprawdzany po stronie serwera, a sesja i rola administratora nie są usuwane.

Kod backendu znajduje się w `backend/afmsreset/`. Funkcję Neon trzeba wdrożyć jako `afmsreset` na tym samym projekcie i gałęzi bazy AFMS. Wymagana zmienna funkcji: `AFMS_RESET_CODE_SHA256` (SHA-256 kodu administratora). Bez wdrożonej funkcji resetów operacja w aplikacji nie zostanie wykonana.

## Pobieranie APK

Każde poprawne wydanie ma trafić do GitHub Releases:

https://github.com/bananek2008/Krokomierz/releases/latest

Workflow `.github/workflows/android.yml` buduje natywny APK, weryfikuje identyfikator `pl.afewmoresteps.app` oraz oryginalny certyfikat, a następnie publikuje APK i archiwum źródeł w GitHub Releases.

## Wymagany klucz podpisujący

Aby APK instalowało się jako aktualizacja poprzedniej wersji bez odinstalowania aplikacji, musi być podpisane tym samym prywatnym kluczem co poprzednia wersja. Oczekiwany odcisk SHA-256 certyfikatu:

`f7f675d1e21b145aa9cabdb3f58678f934bb534b578285e5a99b727c05e196c8`

W ustawieniach repozytorium GitHub → Settings → Secrets and variables → Actions należy dodać:
- `AFMS_KEYSTORE_BASE64` — plik JKS zakodowany base64;
- `AFMS_KEYSTORE_PASSWORD` — hasło magazynu;
- `AFMS_KEY_ALIAS` — alias klucza;
- `AFMS_KEY_PASSWORD` — hasło klucza.

Workflow sprawdza odcisk certyfikatu. Jeżeli nie pasuje do poprzedniej aplikacji, wydanie jest zatrzymywane. Nie wolno generować nowego klucza, jeżeli APK ma aktualizować istniejącą instalację. Klucz prywatny i hasła nie mogą być commitowane do repozytorium.

## Struktura

- `android/` — kompletny projekt natywnej aplikacji Android;
- `backend/afmsreset/` — kod funkcji Neon do resetowania danych administratora;
- `.github/workflows/android.yml` — budowanie i publikowanie APK.
