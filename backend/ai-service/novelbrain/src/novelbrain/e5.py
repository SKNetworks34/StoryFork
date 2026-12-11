"""multilingual-e5-small ONNX 로더. 모델 디렉터리만 받으며 앱·MCP·추적에 의존하지 않는다."""

import hashlib
from pathlib import Path

MODEL = 'intfloat/multilingual-e5-small'
REVISION = '614241f622f53c4eeff9890bdc4f31cfecc418b3'
ONNX_FILE = 'model_qint8_avx512_vnni.onnx'
FILES = {
    ONNX_FILE: 'dd476dd0c2514e9b9be83aeb3853fac0763e0bdf4a71645407587d77c48a2d88',
    'tokenizer.json': '0b44a9d7b51c3c62626640cda0e2c2f70fdacdc25bbbd68038369d14ebdf4c39',
}


class E5Encoder:
    def __init__(self, directory: Path):
        import numpy
        import onnxruntime
        from tokenizers import Tokenizer

        for name, expected in FILES.items():
            with (directory / name).open('rb') as artifact:
                if hashlib.file_digest(artifact, 'sha256').hexdigest() != expected:
                    raise RuntimeError('Unexpected manuscript model artifact')
        self.numpy = numpy
        self.tokenizer = Tokenizer.from_file(str(directory / 'tokenizer.json'))
        self.tokenizer.enable_padding(pad_id=1, pad_token='<pad>')
        options = onnxruntime.SessionOptions()
        options.intra_op_num_threads = 4
        self.session = onnxruntime.InferenceSession(
            str(directory / ONNX_FILE), options, providers=['CPUExecutionProvider'],
        )

    def encode(self, texts: list[str]) -> list[list[float]]:
        """토큰 길이를 확인하고 padding을 제외한 평균을 L2 정규화한다."""
        np = self.numpy
        tokens = self.tokenizer.encode_batch(texts)
        if len(tokens[0].ids) > 512:
            raise ValueError('E5 input exceeds 512 tokens')
        mask = np.array([token.attention_mask for token in tokens], dtype=np.int64)
        states, *_ = self.session.run(None, {
            'input_ids': np.array([token.ids for token in tokens], dtype=np.int64),
            'attention_mask': mask,
            'token_type_ids': np.array([token.type_ids for token in tokens], dtype=np.int64),
        })
        pooled = np.einsum('bsh,bs->bh', states, mask) / mask.sum(axis=1, keepdims=True)
        vectors = pooled / np.linalg.norm(pooled, axis=1, keepdims=True)
        if vectors.shape != (len(texts), 384) or not np.isfinite(vectors).all():
            raise RuntimeError('Invalid E5 result')
        return vectors.tolist()
