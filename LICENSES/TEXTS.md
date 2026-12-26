# The Spanish texts

The app's database is built from Project Gutenberg ebooks (https://www.gutenberg.org)
whose catalog language includes Spanish. Project Gutenberg distributes them as
public domain in the United States. Copyright laws differ elsewhere; check the
laws of your country before using a text outside the US.

The pipeline drops the Project Gutenberg header, footer and license text and splits
each book (HTML edition) into chapters and paragraphs. Because the "Project Gutenberg" trademark
license applies to copies that keep its name and license, the published spanish.db
keeps only the texts themselves and each work's ebook number (works.pg_id, e.g.
2000), and the app says it is not affiliated with Project Gutenberg.

# The dictionary

dictionary.db (the offline Look up) is built from Wiktionary (https://en.wiktionary.org)
Spanish entries, as extracted by github.com/doozan/spanish_data. Wiktionary text is
available under the Creative Commons Attribution-ShareAlike 4.0 license
(https://creativecommons.org/licenses/by-sa/4.0/); the database is a derived work under
the same license. The grammatical analyses (tense, person) are computed by this
project's pipeline/es_morph.py. pipeline/dict_extra.data adds a few entries written
for this project, under the same license.

# The news

The app's News section fetches articles from these feeds to the phone, for personal reading.
Nothing is republished: no article is stored in this repository or its releases.

| source | license of its own texts |
|---|---|
| Pressenza (https://www.pressenza.com/es/) | Creative Commons 4.0 |
| The Conversation (https://theconversation.com/es) | CC BY-ND 4.0 |
| Global Voices (https://es.globalvoices.org) | CC BY 3.0 |
| Agencia SINC (https://www.agenciasinc.es) | Creative Commons 4.0, crediting SINC |

Each article shows its author, source, license and a link to the original. Pictures are left
out, since they often have other terms. SINC also carries some agency (EFE) articles, which its
license may not cover. Publishing the app would need another look at each site's rules (The
Conversation, for one, doesn't allow republishing all its articles systematically).

The app's source code is not covered by this file. Add a LICENSE file at the
repository root for the code.
