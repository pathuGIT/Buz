# Getting Buz-Setup.exe signed by SignPath Foundation

SignPath signs only public open-source projects that it has accepted.
Check the current rules first: https://signpath.org/terms

1. Check the licence. `LICENSE` is MIT; change it now if you want a different open-source licence.
2. Create a public GitHub repository, turn on two-factor sign-in, and upload this folder.
3. Make a release with the unsigned `Buz-Setup.exe` (SignPath requires a released project).
   Describe what Buz does on the download page, and link to `CODE_SIGNING_POLICY.md` there
   and in the README.
4. Fill in the TODO lines in `CODE_SIGNING_POLICY.md`.
5. Apply at https://signpath.org/
6. If accepted, add their signing step to `.github/workflows/build.yml`. Each release then
   needs your approval in SignPath.

Even a signed installer can show a Windows warning while it is still new.
