# Automatisk LED-display i På farten Nav 0.2.0

Android-appen tilføjer en LED-knap i Navigatorens topbjælke. Der skal
ikke erstattes filer på serveren. Min Side, Admin timer og GPS/arbejdstid
benytter fortsat deres eksisterende kode.

## Første opsætning på den enkelte tablet

Mens bussen holder stille:

1. Åbn Navi og log ind. Når bussen er tildelt fra vagtplanen, tryk LED.
2. Tillad Bluetooth (Enheder i nærheden). Tænd Bluetooth og LED-displayet.
   Luk iPixel Color på andre telefoner, så det ikke optager forbindelsen.
3. Vælg Display 1, søg og vælg den faktiske enhed, fx LED_BLE_263C4A23.
4. Display 2 er valgfrit. Lad den være tom hvis det andet display er defekt.
5. Når Start dagen er bekræftet af serveren, sender appen kun det indloggede
   fornavn med store bogstaver, centreret med gul/orange tekst på sort.
   En pause ændrer ikke navnet. Afslut dag sender et sort billede til
   displayet i den bus, som tabletten senest har registreret for vagten.
6. Ved fejl kan man åbne LED og se status eller vælge Send igen.
   Under aktiv vagt forsøger appen igen ved fejl og opdaterer periodisk.
   Et defekt eller ikke tilgængeligt display forhindrer ikke det andet.

Opsætningen er lokal på tabletten og bundet til bussens registreringsnummer.
Kun manuelt valgte enheder med den verificerede 64 × 20 iPixel-protokol
modtager data. Der kræves en tildelt bus. Appen understøtter HRP-2064
(identifikation 133), ikke andre opløsninger eller PIN-beskyttede displays.
Ingen permanente iPixel-programpladser ændres.

Bluetooth-integrationen gælder Android-APK'en, ikke den eksisterende
browsergenvej. Den kræver en opdateret Android System WebView.

## Test

`node tests/led-bridge.test.cjs` tester webbroens læsning af fornavn, aktiv
vagt, pause, bus og afsluttet vagt. APK'en skal bygges og afprøves i
bussen. Den separate browserprøve blev bekræftet på det fysiske display;
selve Android BLE-integrationen har endnu ikke været afprøvet dér.
