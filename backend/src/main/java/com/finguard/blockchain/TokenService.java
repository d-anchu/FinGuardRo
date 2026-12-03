// package com.finguard.blockchain;

// import org.springframework.beans.factory.annotation.Value;
// import org.springframework.stereotype.Service;
// import org.web3j.abi.FunctionEncoder;
// import org.web3j.abi.FunctionReturnDecoder;
// import org.web3j.abi.TypeReference;
// import org.web3j.abi.datatypes.Address;
// import org.web3j.abi.datatypes.Bool;
// import org.web3j.abi.datatypes.Function;
// import org.web3j.abi.datatypes.Type;
// import org.web3j.abi.datatypes.generated.Uint256;
// import org.web3j.crypto.Credentials;
// import org.web3j.crypto.RawTransaction;
// import org.web3j.crypto.TransactionEncoder;
// import org.web3j.protocol.Web3j;
// import org.web3j.protocol.core.DefaultBlockParameterName;
// import org.web3j.protocol.core.methods.request.Transaction;
// import org.web3j.protocol.core.methods.response.EthCall;
// import org.web3j.protocol.core.methods.response.EthSendTransaction;
// import org.web3j.protocol.http.HttpService;
// import org.web3j.tx.RawTransactionManager;
// import org.web3j.utils.Convert;
// import org.web3j.utils.Numeric;

// import java.math.BigInteger;
// import java.util.List;
// import java.util.concurrent.locks.ReentrantLock;

// @Service
// public class TokenService {

//     private final Web3j web3j;
//     private final Credentials treasury;
//     private final long chainId;
//     private final String tokenAddress;
//     private final ReentrantLock sendLock = new ReentrantLock();

//     public TokenService(
//         @Value("${CHAIN_RPC_URL:https://polygon-amoy.drpc.org}") String rpcUrl,
//         @Value("${TREASURY_PRIVATE_KEY}") String treasuryPrivateKey,
//         @Value("${CHAIN_ID:80002}") long chainId,
//         @Value("${TOKEN_ADDRESS}") String tokenAddress
//     ) {
//         this.web3j = Web3j.build(new HttpService(rpcUrl));
//         this.treasury = Credentials.create(treasuryPrivateKey.trim());
//         this.chainId = chainId;
//         this.tokenAddress = tokenAddress.trim();
//     }

//     public Web3j getWeb3j() { return web3j; }
//     public String getTreasuryAddress() { return treasury.getAddress(); }

//     public String transfer(String recipientAddress, BigInteger baseUnits) throws Exception {
//         Function transferFn = new Function(
//             "transfer",
//             List.of(new Address(recipientAddress), new Uint256(baseUnits)),
//             List.of(new TypeReference<Bool>() {})
//         );
//         String encodedData = FunctionEncoder.encode(transferFn);

//         sendLock.lock();
//         try {
//             flushStuckNonces();

//             RawTransactionManager txManager = new RawTransactionManager(web3j, treasury, chainId);
//             BigInteger priorityTip = Convert.toWei("150", Convert.Unit.GWEI).toBigInteger();
//             BigInteger minFloor = Convert.toWei("650", Convert.Unit.GWEI).toBigInteger();
//             BigInteger networkGas = web3j.ethGasPrice().send().getGasPrice();
//             BigInteger maxFee = networkGas.multiply(BigInteger.valueOf(3)).max(minFloor);

//             EthSendTransaction response = txManager.sendEIP1559Transaction(
//                 chainId, priorityTip, maxFee, BigInteger.valueOf(100_000),
//                 tokenAddress, encodedData, BigInteger.ZERO
//             );

//             if (response.hasError()) {
//                 throw new RuntimeException("Blockchain RPC error: " + response.getError().getMessage());
//             }
//             return response.getTransactionHash();
//         } finally {
//             sendLock.unlock();
//         }
//     }

//     private void flushStuckNonces() throws Exception {
//         BigInteger confirmed = web3j.ethGetTransactionCount(
//             treasury.getAddress(), DefaultBlockParameterName.LATEST
//         ).send().getTransactionCount();

//         BigInteger pending = web3j.ethGetTransactionCount(
//             treasury.getAddress(), DefaultBlockParameterName.PENDING
//         ).send().getTransactionCount();

//         if (confirmed.compareTo(pending) >= 0) {
//             return;
//         }

//         BigInteger tip = Convert.toWei("250", Convert.Unit.GWEI).toBigInteger();
//         BigInteger maxFee = Convert.toWei("750", Convert.Unit.GWEI).toBigInteger();

//         for (BigInteger n = confirmed; n.compareTo(pending) < 0; n = n.add(BigInteger.ONE)) {
//             // EIP-1559 self-transfer to bump the stuck nonce: (chainId, nonce, gasLimit, to, value, maxPriorityFee, maxFee)
//             RawTransaction cancelTx = RawTransaction.createEtherTransaction(
//                 chainId, n, BigInteger.valueOf(21_000),
//                 treasury.getAddress(), BigInteger.ZERO, tip, maxFee
//             );
//             byte[] signed = TransactionEncoder.signMessage(cancelTx, chainId, treasury);
//             EthSendTransaction res = web3j.ethSendRawTransaction(Numeric.toHexString(signed)).send();
//             if (res.hasError()) {
//                 String msg = res.getError().getMessage().toLowerCase();
//                 if (!msg.contains("already known") && !msg.contains("nonce too low")) {
//                     throw new RuntimeException("Nonce " + n + " replacement rejected: " + res.getError().getMessage());
//                 }
//             }
//         }

//         for (int i = 0; i < 15; i++) {
//             Thread.sleep(2000);
//             BigInteger nowConfirmed = web3j.ethGetTransactionCount(
//                 treasury.getAddress(), DefaultBlockParameterName.LATEST
//             ).send().getTransactionCount();
//             if (nowConfirmed.compareTo(pending) >= 0) {
//                 return;
//             }
//         }
//     }

//     public BigInteger balanceOf(String walletAddress) throws Exception {
//         Function balanceFn = new Function(
//             "balanceOf",
//             List.of(new Address(walletAddress)),
//             List.of(new TypeReference<Uint256>() {})
//         );
//         String encodedFn = FunctionEncoder.encode(balanceFn);

//         EthCall response = web3j.ethCall(
//             Transaction.createEthCallTransaction(walletAddress, tokenAddress, encodedFn),
//             DefaultBlockParameterName.LATEST
//         ).send();

//         if (response.hasError()) {
//             throw new RuntimeException("Balance read error: " + response.getError().getMessage());
//         }

//         List<Type> decoded = FunctionReturnDecoder.decode(response.getValue(), balanceFn.getOutputParameters());
//         return decoded.isEmpty() ? BigInteger.ZERO : (BigInteger) decoded.get(0).getValue();
//     }
// }



package com.finguard.blockchain;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.web3j.abi.FunctionEncoder;
import org.web3j.abi.FunctionReturnDecoder;
import org.web3j.abi.TypeReference;
import org.web3j.abi.datatypes.Address;
import org.web3j.abi.datatypes.Bool;
import org.web3j.abi.datatypes.Function;
import org.web3j.abi.datatypes.Type;
import org.web3j.abi.datatypes.generated.Uint256;
import org.web3j.crypto.Credentials;
import org.web3j.crypto.RawTransaction;
import org.web3j.crypto.TransactionEncoder;
import org.web3j.protocol.Web3j;
import org.web3j.protocol.core.DefaultBlockParameterName;
import org.web3j.protocol.core.methods.request.Transaction;
import org.web3j.protocol.core.methods.response.EthCall;
import org.web3j.protocol.core.methods.response.EthSendTransaction;
import org.web3j.protocol.http.HttpService;
import org.web3j.tx.RawTransactionManager;
import org.web3j.utils.Convert;
import org.web3j.utils.Numeric;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;

@Service
public class TokenService {

    private volatile Web3j web3j;
    private final List<String> rpcEndpoints;
    private int currentRpcIndex = 0;

    private final Credentials treasury;
    private final long chainId;
    private final String tokenAddress;
    private final ReentrantLock sendLock = new ReentrantLock();

    public TokenService(
        @Value("${CHAIN_RPC_URL:https://polygon-amoy-bor-rpc.publicnode.com}") String primaryRpcUrl,
        @Value("${TREASURY_PRIVATE_KEY}") String treasuryPrivateKey,
        @Value("${CHAIN_ID:80002}") long chainId,
        @Value("${TOKEN_ADDRESS}") String tokenAddress
    ) {
        Set<String> endpoints = new LinkedHashSet<>();
        if (primaryRpcUrl != null && !primaryRpcUrl.isBlank()) {
            endpoints.add(primaryRpcUrl.trim());
        }
        endpoints.add("https://polygon-amoy-bor-rpc.publicnode.com");
        endpoints.add("https://polygon-amoy.api.onfinality.io/public");
        endpoints.add("https://polygon-amoy.gateway.tenderly.co");
        endpoints.add("https://polygon-amoy.drpc.org");

        this.rpcEndpoints = new ArrayList<>(endpoints);
        this.web3j = Web3j.build(new HttpService(this.rpcEndpoints.get(0)));
        this.treasury = Credentials.create(treasuryPrivateKey.trim());
        this.chainId = chainId;
        this.tokenAddress = tokenAddress.trim();
    }

    public Web3j getWeb3j() {
        return web3j;
    }

    public String getTreasuryAddress() {
        return treasury.getAddress();
    }

    public synchronized void rotateRpc() {
        currentRpcIndex = (currentRpcIndex + 1) % rpcEndpoints.size();
        String nextUrl = rpcEndpoints.get(currentRpcIndex);
        this.web3j = Web3j.build(new HttpService(nextUrl));
    }

    public String transfer(String recipientAddress, BigInteger baseUnits) throws Exception {
        Function transferFn = new Function(
            "transfer",
            List.of(new Address(recipientAddress), new Uint256(baseUnits)),
            List.of(new TypeReference<Bool>() {})
        );
        String encodedData = FunctionEncoder.encode(transferFn);

        sendLock.lock();
        try {
            Exception lastError = null;
            for (int attempt = 0; attempt < rpcEndpoints.size(); attempt++) {
                try {
                    flushStuckNonces();

                    RawTransactionManager txManager = new RawTransactionManager(web3j, treasury, chainId);
                    BigInteger priorityTip = Convert.toWei("150", Convert.Unit.GWEI).toBigInteger();
                    BigInteger minFloor = Convert.toWei("650", Convert.Unit.GWEI).toBigInteger();
                    BigInteger networkGas = web3j.ethGasPrice().send().getGasPrice();
                    BigInteger maxFee = networkGas.multiply(BigInteger.valueOf(3)).max(minFloor);

                    EthSendTransaction response = txManager.sendEIP1559Transaction(
                        chainId,
                        priorityTip,
                        maxFee,
                        BigInteger.valueOf(100_000),
                        tokenAddress,
                        encodedData,
                        BigInteger.ZERO
                    );

                    if (response.hasError()) {
                        throw new RuntimeException("Blockchain RPC error: " + response.getError().getMessage());
                    }
                    return response.getTransactionHash();
                } catch (Exception ex) {
                    lastError = ex;
                    rotateRpc();
                }
            }
            throw lastError != null ? lastError : new RuntimeException("All Polygon Amoy RPC endpoints failed");
        } finally {
            sendLock.unlock();
        }
    }

    private void flushStuckNonces() throws Exception {
        BigInteger confirmed = web3j.ethGetTransactionCount(
            treasury.getAddress(), DefaultBlockParameterName.LATEST
        ).send().getTransactionCount();

        BigInteger pending = web3j.ethGetTransactionCount(
            treasury.getAddress(), DefaultBlockParameterName.PENDING
        ).send().getTransactionCount();

        if (confirmed.compareTo(pending) >= 0) {
            return;
        }

        BigInteger tip = Convert.toWei("250", Convert.Unit.GWEI).toBigInteger();
        BigInteger maxFee = Convert.toWei("750", Convert.Unit.GWEI).toBigInteger();

        for (BigInteger n = confirmed; n.compareTo(pending) < 0; n = n.add(BigInteger.ONE)) {
            RawTransaction cancelTx = RawTransaction.createEtherTransaction(
                chainId,
                n,
                BigInteger.valueOf(21_000),
                treasury.getAddress(),
                BigInteger.ZERO,
                tip,
                maxFee
            );
            byte[] signed = TransactionEncoder.signMessage(cancelTx, chainId, treasury);
            EthSendTransaction res = web3j.ethSendRawTransaction(Numeric.toHexString(signed)).send();
            if (res.hasError()) {
                String msg = res.getError().getMessage().toLowerCase();
                if (!msg.contains("already known") && !msg.contains("nonce too low")) {
                    throw new RuntimeException("Nonce " + n + " replacement rejected: " + res.getError().getMessage());
                }
            }
        }

        for (int i = 0; i < 15; i++) {
            Thread.sleep(2000);
            BigInteger nowConfirmed = web3j.ethGetTransactionCount(
                treasury.getAddress(), DefaultBlockParameterName.LATEST
            ).send().getTransactionCount();
            if (nowConfirmed.compareTo(pending) >= 0) {
                return;
            }
        }
    }

    public BigInteger balanceOf(String walletAddress) throws Exception {
        Function balanceFn = new Function(
            "balanceOf",
            List.of(new Address(walletAddress)),
            List.of(new TypeReference<Uint256>() {})
        );
        String encodedFn = FunctionEncoder.encode(balanceFn);

        Exception lastError = null;
        for (int attempt = 0; attempt < rpcEndpoints.size(); attempt++) {
            try {
                EthCall response = web3j.ethCall(
                    Transaction.createEthCallTransaction(walletAddress, tokenAddress, encodedFn),
                    DefaultBlockParameterName.LATEST
                ).send();

                if (response.hasError()) {
                    throw new RuntimeException("Balance read error: " + response.getError().getMessage());
                }

                List<Type> decoded = FunctionReturnDecoder.decode(response.getValue(), balanceFn.getOutputParameters());
                return decoded.isEmpty() ? BigInteger.ZERO : (BigInteger) decoded.get(0).getValue();
            } catch (Exception ex) {
                lastError = ex;
                rotateRpc();
            }
        }
        throw lastError != null ? lastError : new RuntimeException("Failed to read wallet balance from all RPCs");
    }
}
