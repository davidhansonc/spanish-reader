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

The app's source code is not covered by this file. Add a LICENSE file at the
repository root for the code.
