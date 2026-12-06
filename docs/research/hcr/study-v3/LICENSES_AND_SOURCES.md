# Dependencies and sources

Exact Python versions and installed license declarations are recorded in [python-dependencies.json](evidence/python-dependencies.json). The existing lock is `scripts/hcr/requirements.txt`; test dependencies are `scripts/stage3/requirements-test.txt`. Java dependencies remain in the existing Maven POMs. No dependency or model binaries are redistributed by this study; repository notices remain intact.

Model/service metadata and the actual container digest are in [model-and-image.json](evidence/model-and-image.json). The frozen manifest records operating system, CPU/GPU, Java, Python, relevant packages, PostgreSQL and pgvector versions. License metadata is an inventory, not a blanket legal certification; entries without a declared license need upstream review before redistribution.

| Component/reference | Primary source |
|---|---|
| PostgreSQL license and versioned constraints | https://www.postgresql.org/about/licence/ ; https://www.postgresql.org/docs/16/ddl-constraints.html |
| pgvector exact/cosine search and PostgreSQL-style license | https://github.com/pgvector/pgvector |
| Multilingual E5 small, MIT, 384 dimensions | https://huggingface.co/intfloat/multilingual-e5-small |
| Qwen3-Coder-30B-A3B-Instruct, Apache-2.0; local quantization metadata separately captured | https://huggingface.co/Qwen/Qwen3-Coder-30B-A3B-Instruct |
| Reciprocal Rank Fusion, Cormack et al., SIGIR 2009 | https://cormack.uwaterloo.ca/cormack/cormacksigir09-rrf.pdf |
| Randomization/bootstrap in IR, Smucker et al., CIKM 2007 | https://ciir-publications.cs.umass.edu/getpdf.php?id=744 |

The BA fixes the 20-candidate depth, RRF constant 60, sample counts, scenario grouping, seeds in implementation and performance targets. Citations support the methods; they do not establish that this particular experiment improves retrieval. All new code/data/documentation were produced with an AI coding assistant. Human label validation, generated-description faithfulness and the student's independent understanding remain explicit review responsibilities.
