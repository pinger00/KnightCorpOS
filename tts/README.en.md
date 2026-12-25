# The voice service

[Castellano](README.md) · English

A local API for the cloned voice. The model is loaded in the same long-lived thread that does all the speaking. If a request arrives while another is in
progress, it answers 429. Closing the browser does not free the GPU early.

The voice sample must be inside `app/private_voices`. Cloning uses `reference_wav_path`; `prompt_text` is accepted for compatibility but does not continue
the audio. It cannot write arbitrary files, nor does it reveal system paths.

The VoxCPM revision is fixed in `requirements-tts.txt`, and PyTorch/CUDA in `install-tts.sh`. `PREX_VOXCPM_COMPILE=false` avoids compiled CUDA graphs, which
have caused failures; changing it needs a restart.

The model weights are downloaded the first time unless you point it to a folder that already has them. `/health` says `loaded=false` until the first
sentence has been spoken: before that, the voice is not ready.
